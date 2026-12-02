from pathlib import Path
import sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import sys
"""Real loopback TLS tests for the event relay, including two independent phones."""
import copy
import json
import unittest
from unittest.mock import patch
from test_server import RelayTests, server, READ, WRITE


def event():
    return {"schema": 1, "kind": "large_fruit", "eventId": "fruit-event-001", "deviceId": "tablet",
            "deviceName": "测试平板", "plantId": "star", "plantName": "星球花", "slot": "B",
            "weight": 80, "maturity": 50, "estimate": 157.48, "threshold": 150, "observedAt": server.now_ms()}


def node(percent=19):
    data = event()
    for key in ('weight', 'estimate', 'threshold'):
        del data[key]
    data.update(kind='maturity_node', maturity=percent, eventId='node-' + str(percent))
    return data


class AlertTests(RelayTests):
    def setUp(self):
        super().setUp()
        self.store.alerts = server.AlertStore(self.store.folder)
        self.store.alerts.events.clear()
        self.store.alerts.sequence = 0

    def read(self, cursor="", token=READ, kinds=None):
        query = (['after=' + cursor] if cursor else []) + (['kinds=' + kinds] if kinds is not None else [])
        return self.request('/api/alerts' + ('?' + '&'.join(query) if query else ''), token=token)

    def send(self, data=None, token=WRITE):
        return self.request('/api/alerts', 'POST', token, data or event())

    def baseline(self):
        return json.loads(self.read()[2])['cursor']

    def test_alert_reader_requires_read_code(self):
        self.assertEqual(self.read(token=None)[0], 401)
        self.assertEqual(self.read(token=WRITE)[0], 401)

    def test_alert_writer_requires_write_code(self):
        self.assertEqual(self.send(token=READ)[0], 401)

    def test_fresh_subscription_does_not_replay_old_events(self):
        self.send(); self.assertEqual(json.loads(self.read()[2])['alerts'], [])

    def test_explicit_event_reaches_two_independent_phones(self):
        first, second = self.baseline(), self.baseline()
        self.assertTrue(json.loads(self.send()[2])['applied'])
        a, b = json.loads(self.read(first)[2]), json.loads(self.read(second)[2])
        self.assertEqual(a['alerts'], b['alerts']); self.assertEqual(len(a['alerts']), 1)
        self.assertEqual(a['alerts'][0]['plantName'], '星球花')
        self.assertEqual(json.loads(self.read(a['cursor'])[2])['alerts'], [])

    def test_retried_upload_does_not_duplicate(self):
        before = self.baseline(); data = event(); self.send(data)
        self.assertFalse(json.loads(self.send(data)[2])['applied'])
        self.assertEqual(len(json.loads(self.read(before)[2])['alerts']), 1)

    def test_heartbeats_and_snapshots_do_not_create_alerts(self):
        before = self.baseline(); self.publish()
        self.assertEqual(json.loads(self.read(before)[2])['alerts'], [])

    def test_event_state_survives_server_restart(self):
        before = self.baseline(); data = event(); self.send(data)
        self.store.alerts = server.AlertStore(self.store.folder)
        self.assertEqual(len(json.loads(self.read(before)[2])['alerts']), 1)
        self.assertFalse(json.loads(self.send(data)[2])['applied'])

    def test_changed_server_epoch_resets_without_replay(self):
        self.send(); result = json.loads(self.read('0'*32 + ':0')[2])
        self.assertTrue(result['reset']); self.assertEqual(result['alerts'], [])

    def test_invalid_and_duplicate_cursor_rejected(self):
        self.assertEqual(self.read('bad')[0], 400)
        self.assertEqual(self.request('/api/alerts?after=&after=', token=READ)[0], 400)

    def test_old_queued_event_is_acknowledged_but_not_delivered(self):
        data = event(); data['observedAt'] -= server.ALERT_TTL + 1
        self.assertFalse(json.loads(self.send(data)[2])['applied'])

    def test_events_expire_after_fifteen_minutes(self):
        before = self.baseline(); self.send()
        with patch.object(server, 'now_ms', return_value=server.now_ms()+server.ALERT_TTL+1):
            self.assertEqual(json.loads(self.read(before)[2])['alerts'], [])

    def test_only_growing_above_threshold_is_valid(self):
        for key, value in [('maturity', 100), ('maturity', -1), ('estimate', 150), ('estimate', None), ('weight', True), ('kind', 'node'), ('schema', True), ('slot', 'E'), ('plantName', 'bad\nname')]:
            data = event(); data[key] = value
            with self.subTest(key=key, value=value): self.assertEqual(self.send(data)[0], 400)

    def test_alert_extra_fields_never_persist(self):
        data = event(); data['smtp_password'] = 'secret-do-not-store'; self.send(data)
        self.assertNotIn('secret-do-not-store', self.store.alerts.path.read_text(encoding='utf-8'))

    def test_storage_failure_is_retryable_and_does_not_advance_sequence(self):
        sequence = self.store.alerts.sequence
        with patch.object(server.os, 'replace', side_effect=OSError('disk full')):
            self.assertEqual(self.send()[0], 503)
        self.assertEqual(self.store.alerts.sequence, sequence)
        self.assertTrue(json.loads(self.send()[2])['applied'])

    def test_event_limit_and_monotonic_cursor(self):
        before = self.baseline()
        for n in range(server.MAX_ALERTS+3):
            data = event(); data['eventId'] = 'event_' + str(n); self.store.alerts.put(server.alert(data))
        result = json.loads(self.read(before)[2])
        self.assertEqual(len(result['alerts']), server.MAX_ALERTS)
        self.assertEqual(result['alerts'][-1]['sequence'], server.MAX_ALERTS+3)

    def test_all_ten_nodes_are_accepted_without_weight(self):
        before = self.baseline()
        for percent in range(9, 100, 10):
            self.assertEqual(self.send(node(percent))[0], 200)
        result = json.loads(self.read(before, kinds='large_fruit,maturity_node')[2])
        self.assertEqual([e['maturity'] for e in result['alerts']], list(range(9, 100, 10)))
        self.assertTrue(all('weight' not in e and 'estimate' not in e and 'threshold' not in e for e in result['alerts']))

    def test_non_nodes_and_boolean_are_rejected(self):
        for p in [0, 8, 10, 18, 19.1, 50, 100, True, None]:
            with self.subTest(percent=p):
                self.assertEqual(self.send(node(p))[0], 400)

    def test_old_phone_ignores_nodes_and_cursor_still_advances(self):
        before = self.baseline(); self.send(node()); self.send()
        old = json.loads(self.read(before)[2])
        self.assertEqual([e['kind'] for e in old['alerts']], ['large_fruit'])
        self.assertEqual(json.loads(self.read(old['cursor'])[2])['alerts'], [])

    def test_new_phone_receives_mixed_events_in_order(self):
        before = self.baseline(); self.send(); self.send(node())
        new = json.loads(self.read(before, kinds='large_fruit,maturity_node')[2])
        self.assertEqual([e['kind'] for e in new['alerts']], ['large_fruit', 'maturity_node'])
        self.assertEqual(new['kinds'], ['large_fruit', 'maturity_node'])

    def test_repeated_node_upload_is_idempotent(self):
        before = self.baseline(); data = node(); self.send(data)
        self.assertFalse(json.loads(self.send(data)[2])['applied'])
        self.assertEqual(len(json.loads(self.read(before, kinds='maturity_node')[2])['alerts']), 1)

    def test_node_spool_survives_restart_with_weight_events(self):
        before = self.baseline(); self.send(); self.send(node())
        self.store.alerts = server.AlertStore(self.store.folder)
        self.assertEqual(len(json.loads(self.read(before, kinds='large_fruit,maturity_node')[2])['alerts']), 2)

    def test_node_measurements_are_preserved_without_weight_threshold(self):
        before = self.baseline(); data = node(); data.update(weight=123, estimate=456, threshold=789)
        self.assertEqual(self.send(data)[0], 200)
        actual = json.loads(self.read(before, kinds='maturity_node')[2])['alerts'][0]
        self.assertEqual(actual['weight'], 123)
        self.assertEqual(actual['estimate'], 456)
        self.assertNotIn('threshold', actual)

    def test_invalid_or_partial_node_measurements_are_rejected(self):
        for extra in [dict(weight=123), dict(estimate=456), dict(weight=True, estimate=456), dict(weight=123, estimate=None)]:
            data = node(); data.update(extra)
            with self.subTest(extra=extra):
                self.assertEqual(self.send(data)[0], 400)

    def test_unknown_duplicate_and_empty_kinds_are_rejected(self):
        for kinds in ['', 'unknown', 'large_fruit,unknown', 'maturity_node,maturity_node']:
            with self.subTest(kinds=kinds):
                self.assertEqual(self.read(kinds=kinds)[0], 400)
        self.assertEqual(self.request('/api/alerts?kinds=large_fruit&kinds=maturity_node', token=READ)[0], 400)


if __name__ == '__main__':
    # Inherited snapshot tests run separately in test_server.py.
    suite = unittest.TestSuite(AlertTests(name) for name in AlertTests.__dict__ if name.startswith('test_'))
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    raise SystemExit(not result.wasSuccessful())
