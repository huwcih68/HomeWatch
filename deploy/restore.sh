#!/bin/sh
# Restore into a NEW staging database. The live database is never overwritten.
set -eu
cd "$(dirname "$0")/.."
test -s "$1"
db="restore_$(date -u +%Y%m%d_%H%M%S)_$$"
docker compose exec -T postgres pg_restore --list < "$1" > /dev/null
docker compose exec -T postgres createdb -U postgres -T template0 "$db"
docker compose exec -T postgres pg_restore --single-transaction --exit-on-error -U postgres -d "$db" < "$1"
docker compose exec -T postgres psql -U postgres -d "$db" -v ON_ERROR_STOP=1 <<'SQL'
REVOKE ALL ON DATABASE :"DBNAME" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"DBNAME" TO hw_migrator, hw_runtime;
BEGIN;
-- Never revive old codes, viewer grants, pending requests or screen streams.
DELETE FROM pairing_requests;
DELETE FROM screen_sessions;
UPDATE devices SET sharing=false, status='idle', fid=NULL;
UPDATE device_links SET grant_expires_at=NULL;
DELETE FROM location_history WHERE captured_at < now() - interval '7 days';
COMMIT;
SET ROLE hw_runtime;
SELECT count(*) AS links_to_review FROM device_links;
SQL
printf 'Restored for review only: %s\n' "$db"
