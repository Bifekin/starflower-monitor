from pathlib import Path
import sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import sys
import copy
import http.client
import importlib.util
import json
from pathlib import Path
import ssl
import tempfile
import threading
import unittest
from datetime import datetime,timedelta,timezone
from cryptography import x509
from cryptography.hazmat.primitives import hashes,serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from cryptography.x509.oid import NameOID

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location("farm_server",ROOT/'server/server.py')
server=importlib.util.module_from_spec(spec);spec.loader.exec_module(server)
READ="test-read-only-"+"r"*32
WRITE="test-write-only-"+"w"*32

def payload(device="test_pad",sent=None):
    return {"schema":1,"deviceId":device,"deviceName":"测试平板","sentAt":sent if sent is not None else server.now_ms(),"monitoring":True,"status":"等待巡检","plants":[{"id":"star","name":"星球花","capacity":3,"enabled":True,"mode":"weight","fruits":[{"slot":slot,"selected":slot!="A","state":"kept" if slot=="A" else "growing","maturity":None if slot=="A" else 50,"weight":None if slot=="A" else 50,"estimate":None if slot=="A" else 99.01,"observedAt":server.now_ms()} for slot in "ABC"]}]}

class RelayTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder=tempfile.TemporaryDirectory(dir=Path(__file__).resolve().parent);base=Path(cls.folder.name)
        key=rsa.generate_private_key(public_exponent=65537,key_size=2048)
        name=x509.Name([x509.NameAttribute(NameOID.COMMON_NAME,"localhost")]);now=datetime.now(timezone.utc)
        cert=x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key()).serial_number(x509.random_serial_number()).not_valid_before(now-timedelta(minutes=5)).not_valid_after(now+timedelta(days=1)).add_extension(x509.SubjectAlternativeName([x509.DNSName("localhost")]),critical=False).sign(key,hashes.SHA256())
        cls.cert=base/'localhost.pem';cls.key=base/'localhost.key'
        cls.cert.write_bytes(cert.public_bytes(serialization.Encoding.PEM));cls.key.write_bytes(key.private_bytes(serialization.Encoding.PEM,serialization.PrivateFormat.PKCS8,serialization.NoEncryption()))
        ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.load_cert_chain(cls.cert,cls.key)
        cls.client_ctx=ssl.create_default_context(cafile=str(cls.cert))
        cls.config={"read_token":READ,"write_token":WRITE,"public_host":"127.0.0.1","acme_root":str(base/'acme')}
        cls.store=server.Store(base/'state')
        cls.http=server.BoundedServer(('127.0.0.1',0),server.Handler,cls.config,cls.store,ctx)
        cls.thread=threading.Thread(target=cls.http.serve_forever,daemon=True);cls.thread.start()
        cls.challenge=server.BoundedServer(('127.0.0.1',0),server.ChallengeHandler,cls.config,cls.store)
        threading.Thread(target=cls.challenge.serve_forever,daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.http.shutdown();cls.http.server_close();cls.challenge.shutdown();cls.challenge.server_close();cls.folder.cleanup()

    def setUp(self):
        for path in self.store.folder.glob('*.json'):path.unlink()
        self.store.devices.clear()

    def request(self,path,method="GET",token=None,body=None,headers=None,host="localhost",context=None):
        c=http.client.HTTPSConnection(host,self.http.server_port,context=context or self.client_ctx,timeout=5)
        h={"Content-Type":"application/json"};h.update(headers or {})
        if token:h["Authorization"]="Bearer "+token
        if body is not None and not isinstance(body,(str,bytes)):body=json.dumps(body).encode()
        try:c.request(method,path,body=body,headers=h);r=c.getresponse();return r.status,dict(r.getheaders()),r.read()
        finally:c.close()

    def publish(self,data=None):return self.request('/api/snapshot','POST',WRITE,data or payload())
    def test_health_has_no_crop_data(self):
        status,_,body=self.request('/healthz');self.assertEqual(status,200);self.assertEqual(json.loads(body),{"ok":True})
    def test_page_is_a_readonly_viewer(self):
        status,headers,body=self.request('/');self.assertEqual(status,200);self.assertIn('我的农场',body.decode());self.assertIn("frame-ancestors 'none'",headers['Content-Security-Policy'])
    def test_no_anonymous_crop_read(self):self.assertEqual(self.request('/api/status')[0],401)
    def test_writer_cannot_read(self):self.assertEqual(self.request('/api/status',token=WRITE)[0],401)
    def test_reader_cannot_write(self):self.assertEqual(self.request('/api/snapshot','POST',READ,payload())[0],401)
    def test_wrong_write_code_rejected(self):self.assertEqual(self.request('/api/snapshot','POST','wrong',payload())[0],401)
    def test_write_ping_does_not_persist(self):
        self.assertEqual(self.request('/api/ping','POST',WRITE,{})[0],200);self.assertEqual(len(self.store.devices),0)
    def test_read_ping_rejected(self):self.assertEqual(self.request('/api/ping','POST',READ,{})[0],401)
    def test_snapshot_and_view_preserve_readings(self):
        self.assertEqual(self.publish()[0],200);code,headers,body=self.request('/api/status',token=READ);fruit=json.loads(body)['devices'][0]['plants'][0]['fruits'][1]
        self.assertEqual(code,200);self.assertEqual(fruit['weight'],50);self.assertEqual(fruit['estimate'],99.01);self.assertEqual(headers['Cache-Control'],'no-store')
    def test_sensitive_extra_fields_dropped(self):
        data=payload();data['password']='never-store-me';data['plants'][0]['fruits'][0]['raw_ocr']='private';self.publish(data)
        body=self.request('/api/status',token=READ)[2];self.assertNotIn(b'never-store',body);self.assertNotIn(b'raw_ocr',body)
    def test_invalid_identifier_cannot_escape_directory(self):
        data=payload();data['deviceId']='../outside';self.assertEqual(self.publish(data)[0],400)
    def test_newer_state_not_overwritten_by_delayed_upload(self):
        data=payload(sent=server.now_ms()-10);self.publish(data);old=copy.deepcopy(data);old['sentAt']-=1;old['status']='old';response=self.publish(old)
        self.assertFalse(json.loads(response[2])['applied']);self.assertNotEqual(self.store.devices[data['deviceId']]['status'],'old')
    def test_repeated_identical_snapshot_is_idempotent(self):
        data=payload();self.publish(data);received=self.store.devices[data['deviceId']]['receivedAt'];self.assertFalse(json.loads(self.publish(data)[2])['applied']);self.assertEqual(self.store.devices[data['deviceId']]['receivedAt'],received)
    def test_latest_whole_snapshot_removes_deleted_plant(self):
        data=payload(sent=server.now_ms()-5);self.publish(data);data['sentAt']+=1;data['plants']=[];self.publish(data);self.assertEqual(self.store.devices[data['deviceId']]['plants'],[])
    def test_null_node_weights_stay_unknown(self):
        data=payload();data['plants'][0]['mode']='node'
        for f in data['plants'][0]['fruits']:f['weight']=f['estimate']=None
        self.assertEqual(self.publish(data)[0],200);self.assertIsNone(self.store.devices[data['deviceId']]['plants'][0]['fruits'][1]['weight'])
    def test_zero_percent_is_valid(self):
        data=payload();data['plants'][0]['fruits'][1]['maturity']=0;self.assertEqual(self.publish(data)[0],200)
    def test_unknown_and_vacancy_are_distinct(self):
        data=payload();data['plants'][0]['fruits'][1]['state']='empty';data['plants'][0]['fruits'][2]['state']='unread';self.publish(data)
        fruits=self.store.devices[data['deviceId']]['plants'][0]['fruits'];self.assertEqual(fruits[1]['state'],'empty');self.assertEqual(fruits[2]['state'],'unread')
    def test_percentage_out_of_range_rejected(self):
        data=payload();data['plants'][0]['fruits'][1]['maturity']=101;self.assertEqual(self.publish(data)[0],400)
    def test_nonfinite_rejected(self):
        data=payload();data['plants'][0]['fruits'][1]['weight']=float('nan');self.assertEqual(self.publish(data)[0],400)
    def test_future_clock_rejected(self):
        data=payload();data['sentAt']=server.now_ms()+600000;self.assertEqual(self.publish(data)[0],400)
    def test_schema_boolean_not_integer(self):
        data=payload();data['schema']=True;self.assertEqual(self.publish(data)[0],400)
    def test_four_slot_payload(self):
        data=payload();p=data['plants'][0];p['capacity']=4;p['fruits'].append(dict(p['fruits'][1],slot='D'));self.assertEqual(self.publish(data)[0],200)
    def test_wrong_slot_order_rejected(self):
        data=payload();data['plants'][0]['fruits'][1]['slot']='C';self.assertEqual(self.publish(data)[0],400)
    def test_duplicate_plant_ids_rejected(self):
        data=payload();data['plants'].append(copy.deepcopy(data['plants'][0]));self.assertEqual(self.publish(data)[0],400)
    def test_oversized_body_rejected(self):self.assertEqual(self.request('/api/snapshot','POST',WRITE,b'x'*(server.MAX_BODY+1))[0],413)
    def test_invalid_json_rejected(self):self.assertEqual(self.request('/api/snapshot','POST',WRITE,b'{broken')[0],400)
    def test_device_count_is_bounded(self):
        for n in range(8):self.assertEqual(self.publish(payload('pad_'+str(n)))[0],200)
        self.assertEqual(self.publish(payload('extra'))[0],400)
    def test_state_survives_restart(self):
        self.publish();restored=server.Store(self.store.folder);self.assertEqual(len(restored.devices),1);self.assertEqual(next(iter(restored.devices.values()))['deviceName'],'测试平板')
    def test_offline_device_is_marked_stale(self):
        self.publish();next(iter(self.store.devices.values()))['receivedAt']=server.now_ms()-181000;self.assertFalse(self.store.view()['devices'][0]['online'])
    def test_directory_traversal_not_served(self):self.assertEqual(self.request('/../server.py')[0],404)
    def test_certificate_hostname_verification_is_active(self):
        with self.assertRaises(ssl.SSLCertVerificationError):self.request('/healthz',host='127.0.0.1')
    def test_untrusted_certificate_rejected(self):
        with self.assertRaises(ssl.SSLCertVerificationError):self.request('/healthz',context=ssl.create_default_context())
    def test_plain_http_does_not_accept_credentials(self):
        c=http.client.HTTPConnection('127.0.0.1',self.challenge.server_port,timeout=5);c.request('POST','/api/snapshot',body='{}',headers={'Authorization':'Bearer '+WRITE});r=c.getresponse();self.assertEqual(r.status,426);r.read();c.close()
    def test_acme_file_only_from_allowlisted_path(self):
        path=Path(self.config['acme_root'])/'.well-known/acme-challenge';path.mkdir(parents=True,exist_ok=True);(path/'test_challenge').write_text('fixture')
        c=http.client.HTTPConnection('127.0.0.1',self.challenge.server_port,timeout=5);c.request('GET','/.well-known/acme-challenge/test_challenge');r=c.getresponse();self.assertEqual(r.status,200);self.assertEqual(r.read(),b'fixture');c.close()
    def test_read_api_does_not_return_tokens(self):
        self.publish();body=self.request('/api/status',token=READ)[2];self.assertNotIn(READ.encode(),body);self.assertNotIn(WRITE.encode(),body)

if __name__=='__main__':unittest.main(verbosity=2)
