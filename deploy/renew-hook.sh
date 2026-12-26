#!/bin/sh
set -eu
cd /opt/homewatch
case "${RENEWED_LINEAGE##*/}" in
  hw-api)
    sh deploy/install-cert.sh "$RENEWED_LINEAGE" nginx
    docker compose exec -T nginx nginx -t
    docker compose exec -T nginx nginx -s reload
    ;;
  hw-turn)
    sh deploy/install-cert.sh "$RENEWED_LINEAGE" coturn
    docker compose restart coturn
    ;;
esac
