#!/bin/bash
set -euo pipefail
cd /opt/homewatch
umask 077
host=turn.whosecheese.click
certdir=/var/lib/caddy/.local/share/caddy/certificates
src=$(find "$certdir" -mindepth 3 -maxdepth 3 -type f -name "$host.crt" -printf '%T@ %p\n' | sort -nr | head -1 | cut -d' ' -f2-)
test -s "$src"
key=${src%.crt}.key
test -s "$key"
openssl x509 -in "$src" -noout -checkhost "$host" -checkend 86400 >/dev/null
cmp <(openssl x509 -in "$src" -pubkey -noout) <(openssl pkey -in "$key" -pubout)
dest=secrets/coturn
if cmp -s "$src" "$dest/fullchain.pem" && cmp -s "$key" "$dest/privkey.pem"; then exit 0; fi
install -d -m 750 -o 65534 "$dest"
install -m 400 -o 65534 "$src" "$dest/fullchain.pem.next"
install -m 400 -o 65534 "$key" "$dest/privkey.pem.next"
mv -f "$dest/privkey.pem.next" "$dest/privkey.pem"
mv -f "$dest/fullchain.pem.next" "$dest/fullchain.pem"
if docker compose --profile turn ps -q --status running coturn | grep -q .; then
  docker compose --profile turn restart coturn
fi
