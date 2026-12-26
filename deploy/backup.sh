#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
umask 077
dir=${BACKUP_DIR:-./backups}
mkdir -p "$dir"
file="$dir/homewatch-$(date -u +%Y%m%dT%H%M%SZ)-$$.dump"
trap 'rm -f "$file.partial"' EXIT
docker compose exec -T postgres pg_dump -U postgres -d homewatch -Fc -Z 5 \
  --exclude-table-data=public.signaling --exclude-table-data=public.screen_sessions \
  --exclude-table-data=public.pairing_requests > "$file.partial"
docker compose exec -T postgres pg_restore --list < "$file.partial" > /dev/null
mv "$file.partial" "$file"
printf '%s\n' "$file"
