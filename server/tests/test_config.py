from pathlib import Path
import sys
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import sys
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('relay',ROOT/'server/server.py')
relay=importlib.util.module_from_spec(spec);spec.loader.exec_module(relay)

class ConfigTests(unittest.TestCase):
    def validate(self,**changes):
        data={'public_host':'192.0.2.10','read_token':'r'*32,'write_token':'w'*32}
        data.update(changes)
        with tempfile.TemporaryDirectory(dir=Path(__file__).resolve().parent) as folder:
            path=Path(folder)/'config.json';path.write_text(json.dumps(data),encoding='utf-8')
            return relay.config(path)
    def test_ip_config(self):self.assertEqual(self.validate()['public_host'],'192.0.2.10')
    def test_separate_roles_required(self):
        with self.assertRaises(ValueError):self.validate(write_token='r'*32)
    def test_short_code_rejected(self):
        with self.assertRaises(ValueError):self.validate(read_token='short')
    def test_header_control_in_code_rejected(self):
        with self.assertRaises(ValueError):self.validate(read_token='r'*30+'\r\n')
    def test_header_control_in_host_rejected(self):
        with self.assertRaises(ValueError):self.validate(public_host='host\r\nInjected: yes')
    def test_host_cannot_redirect_to_path(self):
        with self.assertRaises(ValueError):self.validate(public_host='example.com/other')

if __name__=='__main__':unittest.main(verbosity=2)
