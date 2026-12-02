#!/bin/sh
# Update only the existing relay program; keep credentials, TLS, state and units.
set -eu
[ "$(id -u)" = 0 ] || { echo 'Run as root (sudo).'; exit 1; }
source_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
target=/opt/starflower-sync/server.py
web_target=/opt/starflower-sync/web/app.js
config=/etc/starflower-sync.json
[ -f "$target" ] && [ -f "$config" ] && [ -f "$web_target" ] && [ -s "$source_dir/web/app.js" ] || { echo 'Existing farm relay or staged viewer not found; stopped.'; exit 1; }
python3 - "$source_dir/server.py" "$config" <<'PY'
import ast, importlib.util, sys
from pathlib import Path
path=Path(sys.argv[1]); ast.parse(path.read_text(encoding='utf-8'))
spec=importlib.util.spec_from_file_location('new_relay',path)
module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
module.config(sys.argv[2])
print('New relay source and existing configuration checked; no credentials printed.')
PY
backup="$target.before-0.11.4-$(date +%Y%m%d-%H%M%S)-$$"
cp -p -- "$target" "$backup"
web_backup="$web_target.before-0.11.4-$(date +%Y%m%d-%H%M%S)-$$"
cp -p -- "$web_target" "$web_backup"
stage="/opt/starflower-sync/.server-0.11.4-$$.py"
web_stage="/opt/starflower-sync/web/.app-0.11.4-$$.js"
install -o root -g root -m 0644 "$source_dir/server.py" "$stage"
install -o root -g root -m 0644 "$source_dir/web/app.js" "$web_stage"
mv -f -- "$web_stage" "$web_target"
mv -f -- "$stage" "$target"
rollback() {
    echo 'Upgrade check failed; restoring previous relay.'
    cp -p -- "$backup" "$target"
    cp -p -- "$web_backup" "$web_target"
    systemctl restart starflower-sync.service
    exit 1
}
systemctl restart starflower-sync.service || rollback
# Bounded wait for startup, then verify the actual read-only HTTPS API with the saved read code.
if ! python3 - "$config" <<'PY'
import json, ssl, sys, time, urllib.request
from pathlib import Path
cfg=json.loads(Path(sys.argv[1]).read_text(encoding='utf-8'))
url='https://'+cfg['public_host']+'/api/alerts?kinds=large_fruit,maturity_node'
for attempt in range(10):
    try:
        request=urllib.request.Request(url,headers={'Authorization':'Bearer '+cfg['read_token']})
        with urllib.request.urlopen(request,timeout=5,context=ssl.create_default_context()) as response:
            body=json.load(response)
        assert isinstance(body['cursor'],str) and isinstance(body['alerts'],list)
        assert body['kinds'] == ['large_fruit', 'maturity_node']
        print('HTTPS event endpoint verified; no events sent and no credentials printed.')
        break
    except Exception:
        if attempt==9: raise SystemExit('HTTPS verification failed.')
        time.sleep(1)
PY
then rollback; fi
systemctl is-active --quiet starflower-sync.service || rollback
printf 'Farm relay updated. Previous program: %s\n' "$backup"
