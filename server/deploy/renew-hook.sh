#!/bin/sh
set -eu
if [ "${RENEWED_LINEAGE:-}" != "/etc/letsencrypt/live/starflower-ip" ]; then
    exit 0
fi
install -d -o farm-sync -g farm-sync -m 0700 /var/lib/starflower-sync/tls
install -o farm-sync -g farm-sync -m 0600 "$RENEWED_LINEAGE/fullchain.pem" /var/lib/starflower-sync/tls/fullchain.pem
install -o farm-sync -g farm-sync -m 0600 "$RENEWED_LINEAGE/privkey.pem" /var/lib/starflower-sync/tls/privkey.pem
if systemctl is-active --quiet starflower-sync.service; then
    systemctl reload starflower-sync.service
fi
