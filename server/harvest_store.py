"""SQLite harvest history. Separate from latest snapshots and notification queues."""
from contextlib import contextmanager
import hashlib
import json
import math
from pathlib import Path
import re
import secrets
import sqlite3
import threading
import time

ID = re.compile(r"[A-Za-z0-9_-]{1,64}\Z")
OUTCOMES = {'pending', 'confirmed', 'not_removed', 'uncertain'}

def now():
    return int(time.time() * 1000)

def ident(value):
    if not isinstance(value, str) or not ID.fullmatch(value):
        raise ValueError('invalid identifier')
    return value

def text(value, maximum):
    if not isinstance(value, str) or not value.strip() or len(value) > maximum or any(ord(c) < 32 for c in value):
        raise ValueError('invalid name')
    return value.strip()

def note(value):
    if not isinstance(value, str):
        raise ValueError('invalid note')
    value = value.replace('\r\n', '\n').replace('\r', '\n')
    if len(value) > 1000 or any((ord(c) < 32 and c not in '\n\t') or ord(c) == 127 for c in value):
        raise ValueError('invalid note')
    return value

def integer(value, minimum=0):
    if type(value) is not int or not minimum <= value <= 9007199254740991:
        raise ValueError('invalid integer')
    return value

def stamp(value):
    value = integer(value, 1)
    if value > now() + 300000:
        raise ValueError('future time')
    return value

def weight(value):
    if isinstance(value, bool) or not isinstance(value, (float, int)) or not math.isfinite(value) or not 0 <= value <= 1e9:
        raise ValueError('invalid weight')
    return float(value)

def encoded(value):
    return json.dumps(value, ensure_ascii=False, allow_nan=False, sort_keys=True, separators=(',', ':'))

class Conflict(Exception):
    pass

class HistoryStore:
    def __init__(self, folder):
        self.path = Path(folder) / 'harvests.sqlite3'
        self.lock = threading.RLock()
        with self.db() as con:
            con.execute('PRAGMA journal_mode=WAL')
            con.executescript(Path(__file__).with_name('harvest_schema.sql').read_text(encoding='utf-8'))
            con.execute("INSERT OR IGNORE INTO stats_meta VALUES ('epoch', ?)", (secrets.token_hex(16),))
            columns = {r['name'] for r in con.execute('PRAGMA table_info(harvest_records)')}
            if 'note' not in columns:
                con.execute("ALTER TABLE harvest_records ADD COLUMN note TEXT NOT NULL DEFAULT '' CHECK (length(note) <= 1000)")
            con.execute("INSERT INTO stats_meta VALUES ('schema', '2') ON CONFLICT(key) DO UPDATE SET value=excluded.value")
            self.epoch = con.execute("SELECT value FROM stats_meta WHERE key='epoch'").fetchone()[0]

    @contextmanager
    def db(self):
        con = sqlite3.connect(self.path, timeout=5)
        con.row_factory = sqlite3.Row
        con.execute('PRAGMA foreign_keys=ON')
        try:
            with con:
                yield con
        finally:
            con.close()

    @staticmethod
    def record(row):
        if row is None:
            return None
        return dict(recordId=row['record_id'], deviceId=row['device_id'], plantId=row['plant_id'],
                    deviceName=row['device_name'], plantName=row['plant_name'], slot=row['slot'], note=row['note'],
                    weight=row['weight_kg'], recordedAt=row['recorded_at'], firstRecordedAt=row['first_recorded_at'],
                    outcome=row['outcome'], source=row['source'], attempts=row['attempt_count'],
                    tabletVersion=row['tablet_version'], revision=row['revision'],
                    deleted=bool(row['deleted']), manualOverride=bool(row['manual_override']), updatedAt=row['updated_at'])

    def get(self, con, key):
        return con.execute('SELECT * FROM harvest_records WHERE record_id=?', (key,)).fetchone()

    def dimensions(self, con, r):
        at = now()
        con.execute('INSERT INTO stats_devices VALUES (?,?,?) ON CONFLICT(device_id) DO UPDATE SET device_name=excluded.device_name,updated_at=excluded.updated_at', (r['deviceId'], r['deviceName'], at))
        con.execute('INSERT INTO stats_plants VALUES (?,?,?,?) ON CONFLICT(device_id,plant_id) DO UPDATE SET plant_name=excluded.plant_name,updated_at=excluded.updated_at', (r['deviceId'], r['plantId'], r['plantName'], at))

    def change(self, con, key):
        at = now()
        seq = con.execute('INSERT INTO stats_change_log(record_id,payload_json,changed_at) VALUES (?,?,?)', (key, '{}', at)).lastrowid
        con.execute('UPDATE harvest_records SET revision=?,updated_at=? WHERE record_id=?', (seq, at, key))
        record = self.record(self.get(con, key))
        con.execute('UPDATE stats_change_log SET payload_json=? WHERE seq=?', (encoded(record), seq))
        return record

    def insert(self, con, r, source):
        self.dimensions(con, r)
        at = now()
        con.execute('''INSERT INTO harvest_records(record_id,device_id,plant_id,device_name,plant_name,slot,
            weight_kg,recorded_at,first_recorded_at,outcome,source,attempt_count,tablet_version,manual_override,created_at,updated_at,note)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)''',
            (r['recordId'], r['deviceId'], r['plantId'], r['deviceName'], r['plantName'], r['slot'], r['weight'], r['recordedAt'],
             r['firstRecordedAt'], r['outcome'], source, r['attempts'], r['tabletVersion'], int(source == 'manual'), at, at, note(r.get('note', ''))))
        return self.change(con, r['recordId'])

    def clean_capture(self, raw):
        if not isinstance(raw, dict):
            raise ValueError('invalid record')
        r = {key: ident(raw.get(key)) for key in ('recordId', 'deviceId', 'plantId')}
        r.update(deviceName=text(raw.get('deviceName'), 60), plantName=text(raw.get('plantName'), 30),
                 slot=raw.get('slot'), weight=weight(raw.get('weight')), recordedAt=stamp(raw.get('recordedAt')),
                 firstRecordedAt=stamp(raw.get('firstRecordedAt')), outcome=raw.get('outcome'),
                 attempts=integer(raw.get('attempts'), 1), tabletVersion=integer(raw.get('tabletVersion'), 1))
        if r['slot'] not in ('A', 'B', 'C', 'D') or r['outcome'] not in OUTCOMES or r['firstRecordedAt'] > r['recordedAt']:
            raise ValueError('invalid capture')
        return r

    def upload(self, raw):
        if not isinstance(raw, dict) or type(raw.get('schema')) is not int or raw['schema'] != 1:
            raise ValueError('invalid schema')
        values = raw.get('records')
        if not isinstance(values, list) or not 1 <= len(values) <= 25:
            raise ValueError('invalid batch')
        records = [self.clean_capture(item) for item in values]
        if len({r['recordId'] for r in records}) != len(records):
            raise ValueError('duplicate record')
        reply = []
        with self.lock, self.db() as con:
            for r in records:
                old = self.get(con, r['recordId'])
                if old is None:
                    result = self.insert(con, r, 'tablet')
                else:
                    if old['source'] != 'tablet' or old['device_id'] != r['deviceId'] or old['plant_id'] != r['plantId']:
                        raise ValueError('record identity mismatch')
                    if r['tabletVersion'] > old['tablet_version']:
                        if old['deleted'] or old['manual_override']:
                            con.execute('UPDATE harvest_records SET tablet_version=? WHERE record_id=?', (r['tabletVersion'], r['recordId']))
                        else:
                            self.dimensions(con, r)
                            con.execute('''UPDATE harvest_records SET device_name=?,plant_name=?,slot=?,weight_kg=?,recorded_at=?,
                                outcome=?,attempt_count=?,tablet_version=? WHERE record_id=?''',
                                (r['deviceName'], r['plantName'], r['slot'], r['weight'], r['recordedAt'], r['outcome'], r['attempts'], r['tabletVersion'], r['recordId']))
                            self.change(con, r['recordId'])
                    result = self.record(self.get(con, r['recordId']))
                reply.append({'ackVersion': r['tabletVersion'], 'record': result})
        return {'ok': True, 'epoch': self.epoch, 'records': reply}

    def changes(self, cursor='', until=None, limit=200):
        limit = integer(limit, 1)
        if limit > 200:
            raise ValueError('page too large')
        after, reset = 0, False
        if cursor:
            if not re.fullmatch(r'[a-f0-9]{32}:[0-9]{1,18}', cursor):
                raise ValueError('invalid cursor')
            epoch, value = cursor.split(':'); after = int(value)
            if epoch != self.epoch:
                after, reset = 0, True
        with self.lock, self.db() as con:
            head = con.execute('SELECT COALESCE(MAX(seq),0) FROM stats_change_log').fetchone()[0]
            if after > head:
                after, reset = 0, True
            watermark = head if until is None or reset else integer(until)
            if not after <= watermark <= head:
                raise ValueError('invalid watermark')
            rows = con.execute('SELECT seq,payload_json FROM stats_change_log WHERE seq>? AND seq<=? ORDER BY seq LIMIT ?', (after, watermark, limit+1)).fetchall()
            more = len(rows) > limit
            rows = rows[:limit]
            last = rows[-1]['seq'] if more else watermark
            changes = [json.loads(row['payload_json']) for row in rows]
            for item in changes:
                item.setdefault('note', '')
            return dict(schema=1, noteSupported=True, epoch=self.epoch, cursor=self.epoch+':'+str(last), watermark=watermark,
                        hasMore=more, reset=reset, changes=changes, serverTime=now())

    def mutate(self, raw):
        if not isinstance(raw, dict) or raw.get('schema') != 1 or type(raw.get('schema')) is not int:
            raise ValueError('invalid schema')
        operation, key = ident(raw.get('operationId')), ident(raw.get('recordId'))
        digest = hashlib.sha256(encoded(raw).encode()).hexdigest()
        with self.lock, self.db() as con:
            prior = con.execute('SELECT request_hash,result_json FROM stats_operations WHERE operation_id=?', (operation,)).fetchone()
            if prior:
                if prior['request_hash'] != digest:
                    raise Conflict('操作编号已用于其他修改，请重新同步')
                return json.loads(prior['result_json'])
            if raw.get('epoch') != self.epoch:
                raise Conflict('服务器数据库已变化，请先主动同步')
            action, expected = raw.get('type'), integer(raw.get('expectedRevision'))
            old = self.get(con, key)
            if action == 'create':
                if old is not None or expected != 0:
                    raise Conflict('记录已存在，请先主动同步')
                values = raw.get('values', {})
                r = dict(recordId=key, deviceId='manual-'+ident(raw.get('clientId'))[:40], deviceName='手工记录',
                         plantId='manual', plantName=text(values.get('plantName'), 30), slot='-', weight=weight(values.get('weight')),
                         recordedAt=stamp(values.get('recordedAt')), outcome=values.get('outcome', 'confirmed'), attempts=1, tabletVersion=0,
                         note=note(values.get('note', '')))
                if r['outcome'] not in OUTCOMES:
                    raise ValueError('invalid outcome')
                r['firstRecordedAt'] = r['recordedAt']
                result = self.insert(con, r, 'manual')
            elif action in ('update', 'delete'):
                if old is None or old['deleted'] or old['revision'] != expected:
                    raise Conflict('该记录已被修改或删除，请先主动同步后重新确认')
                if action == 'delete':
                    con.execute('UPDATE harvest_records SET deleted=1,manual_override=1 WHERE record_id=?', (key,))
                else:
                    values = raw.get('values', {})
                    name = text(values.get('plantName', old['plant_name']), 30)
                    kg = weight(values.get('weight', old['weight_kg']))
                    at = stamp(values.get('recordedAt', old['recorded_at']))
                    outcome = values.get('outcome', old['outcome'])
                    remark = note(values.get('note', old['note']))
                    if outcome not in OUTCOMES:
                        raise ValueError('invalid outcome')
                    con.execute('UPDATE harvest_records SET plant_name=?,weight_kg=?,recorded_at=?,outcome=?,note=?,manual_override=1 WHERE record_id=?', (name, kg, at, outcome, remark, key))
                result = self.change(con, key)
            else:
                raise ValueError('invalid operation')
            response = {'ok': True, 'epoch': self.epoch, 'record': result}
            con.execute('INSERT INTO stats_operations VALUES (?,?,?,?)', (operation, digest, encoded(response), now()))
            return response
