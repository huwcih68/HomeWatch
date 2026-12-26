#!/bin/sh
set -eu
umask 077
bind=${TURN_BIND_IPV4:-$PUBLIC_IPV4}
port=${TURN_PORT:-3478}
case "$port" in *[!0-9]*) exit 2;; esac
test "$port" -ge 1024 && test "$port" -le 65535 && test "$port" -ne 5349 || exit 2
case "$PUBLIC_IPV4$bind" in *[!0-9.]*) exit 2;; esac
case "$TURN_HOST" in *[!a-zA-Z0-9.-]*) exit 2;; esac
case "$TURN_SECRET" in *[!a-fA-F0-9]*) exit 2;; esac
test "${#TURN_SECRET}" -ge 32
test -r /etc/edge/fullchain.pem && test -r /etc/edge/privkey.pem || exit 3
external=$PUBLIC_IPV4
if [ "$bind" != "$PUBLIC_IPV4" ]; then external=$PUBLIC_IPV4/$bind; fi
cat > /tmp/turnserver.conf <<EOF
listening-ip=$bind
relay-ip=$bind
external-ip=$external
listening-port=$port
tls-listening-port=5349
min-port=49160
max-port=49259
realm=$TURN_HOST
server-name=$TURN_HOST
fingerprint
use-auth-secret
static-auth-secret=$TURN_SECRET
cert=/etc/edge/fullchain.pem
pkey=/etc/edge/privkey.pem
no-dtls
no-tcp-relay
no-cli
no-multicast-peers
stale-nonce=600
user-quota=8
total-quota=64
max-bps=1000000
relay-threads=1
pidfile=/tmp/turnserver.pid
simple-log
log-file=/dev/null
no-stdout-log
denied-peer-ip=0.0.0.0-0.255.255.255
denied-peer-ip=10.0.0.0-10.255.255.255
denied-peer-ip=100.64.0.0-100.127.255.255
denied-peer-ip=127.0.0.0-127.255.255.255
denied-peer-ip=169.254.0.0-169.254.255.255
denied-peer-ip=172.16.0.0-172.31.255.255
denied-peer-ip=192.0.0.0-192.0.0.255
denied-peer-ip=192.168.0.0-192.168.255.255
denied-peer-ip=198.18.0.0-198.19.255.255
denied-peer-ip=224.0.0.0-255.255.255.255
denied-peer-ip=::1
denied-peer-ip=fc00::-fdff:ffff:ffff:ffff:ffff:ffff:ffff:ffff
denied-peer-ip=fe80::-febf:ffff:ffff:ffff:ffff:ffff:ffff:ffff
EOF
unset TURN_SECRET
exec turnserver -c /tmp/turnserver.conf
