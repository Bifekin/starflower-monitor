#!/bin/sh
# Existing relay upgrade. Credentials, TLS, snapshots and harvest data are preserved.
set -eu
[ "$(id -u)" = 0 ] || { echo 'Run as root (sudo).'; exit 1; }
source_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
target=/opt/starflower-sync
config=/etc/starflower-sync.json
[ -f "$target/server.py" ] && [ -f "$config" ] || { echo 'Existing relay not found; stopped.'; exit 1; }
python3 - "$source_dir" "$config" <<'PY'
import ast, sys, tempfile
from pathlib import Path
root=Path(sys.argv[1]);sys.path.insert(0,str(root))
for name in ('server.py','harvest_store.py'): ast.parse((root/name).read_text(encoding='utf-8'))
import server
from harvest_store import HistoryStore
server.config(sys.argv[2])
with tempfile.TemporaryDirectory() as folder:
    db=HistoryStore(folder)
    assert db.changes()['changes']==[]
print('Source, history schema and existing configuration verified; no credentials printed.')
PY
backup="$target/backups/0.12.3-$(date +%Y%m%d-%H%M%S)-$$"
install -d -m 0700 "$backup"
for name in server.py harvest_store.py harvest_schema.sql web/app.js; do
    [ -s "$source_dir/$name" ] || { echo 'Incomplete upgrade package.'; exit 1; }
    if [ -f "$target/$name" ]; then
        install -d -m 0700 "$backup/$(dirname "$name")"
        cp -p -- "$target/$name" "$backup/$name"
    fi
done
# SQLite online backup includes committed WAL content; never copy a running database blindly.
python3 - "$config" "$backup" <<'PY'
import json, sqlite3, sys
from contextlib import closing
from pathlib import Path
cfg=json.loads(Path(sys.argv[1]).read_text());db=Path(cfg['state_dir'])/'harvests.sqlite3'
if db.exists():
    with closing(sqlite3.connect(db)) as src, closing(sqlite3.connect(Path(sys.argv[2])/'harvests.sqlite3')) as dst: src.backup(dst)
    print('Existing harvest database backed up.')
PY
rollback() {
    trap - HUP INT TERM EXIT
    echo 'Upgrade failed; restoring previous program. Harvest data is retained.'
    for name in server.py harvest_store.py harvest_schema.sql web/app.js; do
        if [ -f "$backup/$name" ]; then cp -p -- "$backup/$name" "$target/$name"; fi
    done
    systemctl restart starflower-sync.service || true
    exit 1
}
trap rollback HUP INT TERM EXIT
for name in harvest_store.py harvest_schema.sql web/app.js server.py; do
    install -o root -g root -m 0644 "$source_dir/$name" "$target/$name.new-$$"
    mv -f -- "$target/$name.new-$$" "$target/$name"
done
systemctl restart starflower-sync.service
python3 - "$config" <<'PY'
import json, ssl, sys, time, urllib.request
from pathlib import Path
cfg=json.loads(Path(sys.argv[1]).read_text());root='https://'+cfg['public_host']
def get(path,role):
    request=urllib.request.Request(root+path,headers={'Authorization':'Bearer '+cfg[role+'_token']})
    with urllib.request.urlopen(request,timeout=5,context=ssl.create_default_context()) as r:return json.load(r)
for attempt in range(10):
    try:
        for role in ('read','write'):
            page=get('/api/harvests/changes?limit=1',role)
            assert page['schema']==1 and page.get('noteSupported') is True and isinstance(page['changes'],list) and ':' in page['cursor']
        assert get('/api/alerts?kinds=large_fruit,maturity_node','read')['kinds']==['large_fruit','maturity_node']
        print('HTTPS notes, history and original alerts verified. No test harvests or alerts created.')
        break
    except Exception:
        if attempt==9:raise SystemExit('HTTPS verification failed.')
        time.sleep(1)
PY
systemctl is-active --quiet starflower-sync.service
trap - HUP INT TERM EXIT
printf 'History upgrade 0.12.3 complete. Backup: %s\n' "$backup"
