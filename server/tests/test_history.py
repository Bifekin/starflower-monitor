from pathlib import Path
import sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import copy
from contextlib import closing
import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
import uuid

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from harvest_store import HistoryStore, Conflict, now
from test_server import RelayTests, READ, WRITE

def capture(key='fruit',version=1,**fields):
    at=now()-1000
    r=dict(recordId=key,deviceId='pad',plantId='star',deviceName='平板',plantName='星球花',slot='A',weight=123.45,recordedAt=at,firstRecordedAt=at,outcome='pending',attempts=1,tabletVersion=version)
    r.update(fields);return r

class HistoryTests(unittest.TestCase):
    def setUp(self):
        self.folder=tempfile.TemporaryDirectory(dir=Path(__file__).parent);self.s=HistoryStore(self.folder.name)
    def tearDown(self):self.folder.cleanup()
    def upload(self,r):return self.s.upload(dict(schema=1,records=[r]))['records'][0]['record']
    def op(self,r,kind='update',**values):
        return dict(schema=1,operationId=uuid.uuid4().hex,recordId=r['recordId'],clientId='phone',epoch=self.s.epoch,type=kind,expectedRevision=r['revision'],values=values)
    def query(self,sql):
        with self.s.db() as c:return [tuple(r) for r in c.execute(sql)]
    def test_schema_relations_and_views(self):
        self.upload(capture());self.assertEqual(self.query('PRAGMA foreign_key_check'),[])
        self.assertEqual(len(self.query("SELECT name FROM sqlite_master WHERE type='view'")),4)
    def test_notes_default_empty_and_capture_cannot_supply_note(self):
        r=self.upload(capture(note='ignored capture field'))
        self.assertEqual(r['note'],'');self.assertTrue(self.s.changes()['noteSupported'])
    def test_notes_edit_clear_and_old_client_preserves(self):
        r=self.upload(capture(outcome='confirmed'));key=r['recordId']
        r=self.s.mutate(self.op(r,note='特别大\n第二行'))['record'];self.assertEqual(r['note'],'特别大\n第二行')
        r=self.s.mutate(self.op(r,weight=150))['record'];self.assertEqual(r['note'],'特别大\n第二行')
        self.assertEqual(self.upload(capture(version=99,weight=999))['note'],'特别大\n第二行')
        r=self.s.mutate(self.op(r,note=''))['record'];self.assertEqual(r['note'],'');self.assertEqual(r['recordId'],key)
    def test_notes_manual_create_normalize_validate_and_restart(self):
        op=self.op(dict(recordId='notes-manual',revision=0),'create',plantName='星球花',weight=30,recordedAt=now(),note='  多行\r\n备注\t✓  ')
        r=self.s.mutate(op)['record'];self.assertEqual(r['note'],'  多行\n备注\t✓  ')
        self.assertEqual(HistoryStore(self.folder.name).changes()['changes'][-1]['note'],r['note'])
        for bad in [None,123,'x'*1001,'bad\x00note','bad\x7fnote']:
            with self.subTest(note=bad),self.assertRaises(ValueError):self.s.mutate(self.op(r,note=bad))
        self.assertEqual(self.s.mutate(self.op(r,note='字'*1000))['record']['note'],'字'*1000)
    def test_notes_migration_from_schema_one_keeps_ids_weights_epoch_and_old_changes(self):
        r=self.upload(capture(outcome='confirmed'));legacy=Path(self.folder.name)/'legacy';legacy.mkdir()
        schema=Path(__file__).resolve().parents[2]/'outputs/starflower-cloud/source/harvest_schema.sql'
        old=schema.read_text(encoding='utf-8').replace("    note TEXT NOT NULL DEFAULT '' CHECK (length(note) <= 1000),\n",'')
        with closing(sqlite3.connect(legacy/'harvests.sqlite3')) as c:
            c.executescript(old);c.execute('ATTACH DATABASE ? AS original',(str(self.s.path),))
            for table in ['stats_devices','stats_plants','harvest_records','stats_meta']:
                columns=','.join(row[1] for row in c.execute('PRAGMA table_info('+table+')'))
                c.execute('INSERT INTO '+table+'('+columns+') SELECT '+columns+' FROM original.'+table)
            old_record=dict(r);old_record.pop('note');c.execute('INSERT INTO stats_change_log VALUES (?,?,?,?)',(r['revision'],r['recordId'],json.dumps(old_record),now()))
            c.execute("UPDATE stats_meta SET value='1' WHERE key='schema'");c.commit()
        upgraded=HistoryStore(legacy);self.assertEqual(upgraded.epoch,self.s.epoch)
        self.assertEqual(upgraded.changes()['changes'][0]['note'],'')
        with upgraded.db() as c:
            row=c.execute('SELECT * FROM harvest_records').fetchone();self.assertEqual(row['record_id'],r['recordId']);self.assertEqual(row['weight_kg'],r['weight']);self.assertEqual(row['note'],'')
            self.assertEqual(c.execute("SELECT value FROM stats_meta WHERE key='schema'").fetchone()[0],'2')
        self.assertEqual(HistoryStore(legacy).changes()['changes'][0]['recordId'],r['recordId'])
    def test_pending_not_removed_uncertain_excluded(self):
        for result in ['pending','not_removed','uncertain']:self.upload(capture(result,outcome=result))
        self.assertEqual(self.query('SELECT COUNT(*) FROM v_confirmed_harvests'),[(0,)])
    def test_confirmed_summary_distribution_and_beijing_date(self):
        for i,w in enumerate([10,20,30]):self.upload(capture(str(i),outcome='confirmed',weight=w,recordedAt=1767198600000,firstRecordedAt=1767198600000))
        self.assertEqual(self.query('SELECT fruit_count,average_kg,min_kg,max_kg,total_kg FROM v_plant_weight_summary'),[(3,20,10,30,60)])
        self.assertEqual(self.query('SELECT SUM(fruit_count) FROM v_weight_distribution_10kg'),[(3,)])
        self.assertEqual(self.query('SELECT harvest_date FROM v_daily_harvests'),[('2026-01-01',)])
    def test_retry_versions_reuse_one_record(self):
        r=capture();a=self.upload(r);r.update(tabletVersion=3,attempts=2,outcome='confirmed');b=self.upload(r)
        self.assertEqual(self.query('SELECT COUNT(*) FROM harvest_records'),[(1,)])
        self.assertGreater(b['revision'],a['revision']);self.assertEqual(b['attempts'],2)
    def test_duplicate_and_stale_upload_do_not_regress(self):
        r=capture(version=3,outcome='confirmed');a=self.upload(r);self.assertEqual(a,self.upload(r));self.upload(capture(version=1))
        self.assertEqual(self.query('SELECT outcome FROM harvest_records'),[('confirmed',)])
        self.assertEqual(self.query('SELECT COUNT(*) FROM stats_change_log'),[(1,)])
    def test_edit_freezes_late_tablet_updates(self):
        r=self.upload(capture());op=self.op(r,weight=456,plantName='修改名称',outcome='confirmed');self.s.mutate(op)
        ack=self.upload(capture(version=99,weight=999,outcome='confirmed'))
        self.assertEqual(ack['weight'],456);self.assertTrue(ack['manualOverride']);self.assertEqual(ack['tabletVersion'],99)
    def test_deleted_record_does_not_resurrect(self):
        r=self.upload(capture(outcome='confirmed'));self.s.mutate(self.op(r,'delete'));ack=self.upload(capture(version=100,outcome='confirmed'))
        self.assertTrue(ack['deleted']);self.assertEqual(self.query('SELECT COUNT(*) FROM v_confirmed_harvests'),[(0,)])
    def test_exact_operation_replay_returns_original_receipt(self):
        r=self.upload(capture());op=self.op(r,weight=100);a=self.s.mutate(op);self.s.mutate(self.op(a['record'],weight=200))
        self.assertEqual(self.s.mutate(op),a);self.assertEqual(self.query('SELECT weight_kg FROM harvest_records'),[(200,)])
    def test_operation_id_cannot_be_reused_for_different_edit(self):
        op=self.op(self.upload(capture()),weight=100);self.s.mutate(op);op['values']['weight']=200
        with self.assertRaises(Conflict):self.s.mutate(op)
    def test_two_devices_conflict(self):
        r=self.upload(capture());self.s.mutate(self.op(r,weight=100))
        with self.assertRaises(Conflict):self.s.mutate(self.op(r,weight=200))
    def test_manual_create_is_distinct_and_idempotent(self):
        op=self.op(dict(recordId='manual1',revision=0),'create',plantName='星球花',weight=50,recordedAt=now(),outcome='confirmed');a=self.s.mutate(op)
        self.assertEqual(a,self.s.mutate(op));self.assertEqual(a['record']['source'],'manual');self.assertEqual(a['record']['deviceId'],'manual-phone')
    def test_epoch_requires_new_manual_sync(self):
        op=self.op(dict(recordId='manual1',revision=0),'create');op['epoch']='0'*32
        with self.assertRaises(Conflict):self.s.mutate(op)
    def test_changes_include_edits_and_tombstones(self):
        r=self.upload(capture());first=self.s.changes();r=self.s.mutate(self.op(r,weight=234))['record'];self.s.mutate(self.op(r,'delete'))
        changes=self.s.changes(first['cursor'])['changes'];self.assertEqual([r['weight'] for r in changes],[234,234]);self.assertTrue(changes[-1]['deleted'])
    def test_paging_has_frozen_watermark(self):
        for i in range(3):self.upload(capture(str(i)))
        first=self.s.changes(limit=1);self.upload(capture('new'));second=self.s.changes(first['cursor'],first['watermark'],1);third=self.s.changes(second['cursor'],first['watermark'],1)
        self.assertTrue(second['hasMore']);self.assertFalse(third['hasMore']);self.assertEqual(third['changes'][0]['recordId'],'2');self.assertEqual(self.s.changes(third['cursor'])['changes'][0]['recordId'],'new')
    def test_epoch_and_ahead_cursor_reset(self):
        self.upload(capture());self.assertTrue(self.s.changes('0'*32+':20')['reset']);self.assertTrue(self.s.changes(self.s.epoch+':99')['reset'])
    def test_batch_rollback_on_identity_error(self):
        self.upload(capture());bad=capture();bad['deviceId']='other'
        with self.assertRaises(ValueError):self.s.upload(dict(schema=1,records=[capture('new'),bad]))
        self.assertEqual(self.query('SELECT COUNT(*) FROM harvest_records'),[(1,)])
    def test_invalid_values_and_identifiers(self):
        for fields in [dict(weight=float('nan')),dict(weight=float('inf')),dict(weight=-1),dict(weight=True),dict(weight=1e10),dict(recordedAt=now()+999999),dict(recordId='../bad'),dict(plantName='\n'),dict(attempts=0),dict(slot='E')]:
            with self.subTest(fields=fields),self.assertRaises((ValueError,TypeError)):self.upload(capture(**fields))
    def test_names_safe_and_sensitive_extras_dropped(self):
        self.upload(capture(plantName="x'); DROP TABLE harvest_records;--"[:30],secret='must-not-persist'))
        self.assertNotIn('must-not-persist',json.dumps(self.s.changes()));self.assertEqual(self.query('SELECT COUNT(*) FROM harvest_records'),[(1,)])
    def test_restart_and_sqlite_backup_keep_data(self):
        self.upload(capture(outcome='confirmed'));other=HistoryStore(self.folder.name);self.assertEqual(other.epoch,self.s.epoch);self.assertEqual(len(other.changes()['changes']),1)
        with self.s.db() as c,closing(sqlite3.connect(Path(self.folder.name)/'backup.db')) as b:c.backup(b)
        with closing(sqlite3.connect(Path(self.folder.name)/'backup.db')) as c:self.assertEqual(c.execute('SELECT COUNT(*) FROM harvest_records').fetchone()[0],1)

class HistoryApiTests(RelayTests):
    def test_stats_auth_scopes(self):
        for token in [None,'wrong']:self.assertEqual(self.request('/api/harvests/changes',token=token)[0],401)
        for token in [READ,WRITE]:self.assertEqual(self.request('/api/harvests/changes',token=token)[0],200)
        self.assertEqual(self.request('/api/harvests/upload','POST',READ,dict(schema=1,records=[capture(uuid.uuid4().hex)]))[0],401)
    def test_upload_and_phone_crud_with_revision(self):
        key=uuid.uuid4().hex;code,_,body=self.request('/api/harvests/upload','POST',WRITE,dict(schema=1,records=[capture(key)]));self.assertEqual(code,200);r=json.loads(body)['records'][0]['record']
        op=dict(schema=1,operationId=uuid.uuid4().hex,recordId=key,epoch=self.store.history.epoch,expectedRevision=r['revision'],type='update',values=dict(weight=300,outcome='confirmed'))
        self.assertEqual(self.request('/api/harvests/mutate','POST',READ,op)[0],200);op['operationId']=uuid.uuid4().hex;self.assertEqual(self.request('/api/harvests/mutate','POST',READ,op)[0],409)
    def test_history_query_validation(self):
        for query in ['after=bad','limit=0','limit=201','until=-1','after=&after=','unexpected=1']:
            with self.subTest(query=query):self.assertEqual(self.request('/api/harvests/changes?'+query,token=READ)[0],400)
    def test_history_post_invalid_and_unauthed(self):
        self.assertEqual(self.request('/api/harvests/mutate','POST',None,{})[0],401)
        self.assertEqual(self.request('/api/harvests/upload','POST',WRITE,dict(schema=1,records=[]))[0],400)

if __name__=='__main__':unittest.main()
