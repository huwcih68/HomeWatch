#!/bin/sh
# Usage: sh deploy/install-cert.sh /etc/letsencrypt/live/hw-api nginx
set -eu
cd "$(dirname "$0")/.."
case "$2" in
  nginx) uid=0 ;;
  coturn) uid=65534 ;;
  *) exit 2 ;;
esac
dest=${SECRETS_DIR:-./secrets}/$2
install -d -m 750 -o "$uid" "$dest"
for file in fullchain.pem privkey.pem; do
  install -m 400 -o "$uid" "$1/$file" "$dest/$file.next"
  mv "$dest/$file.next" "$dest/$file"
done
