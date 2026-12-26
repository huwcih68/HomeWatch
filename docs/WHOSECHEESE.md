# Triển khai HomeWatch tại api.whosecheese.click

## VPS Oracle đang dùng chung Caddy

HomeWatch nằm ở `/opt/homewatch`, dùng project Compose `homewatch`. Giữ nguyên `.env`, `secrets/`, `backups/` và các volume khi cập nhật. Không chạy quy trình cài mới, Certbot hay UFW trong README trên máy đang hoạt động. Dùng [quy trình cập nhật và sao lưu](BACKEND.md) và giữ các tùy chỉnh sau.

- Caddy trên host quản lý cổng 80, 443 và tự cấp chứng chỉ Let's Encrypt. Caddyfile import `/etc/caddy/homewatch.caddy`. Bản mẫu trong [deploy/oracle](../deploy/oracle/) có danh sách IP Cloudflare, cần đối chiếu định kỳ với danh sách chính thức. Chỉ nạp lại sau khi `caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile` thành công.
- Giữ bản sao `deploy/oracle/docker-compose.override.yml` ở `/opt/homewatch/docker-compose.override.yml` cùng file Compose chính. Dùng Docker Compose 2.24.4 trở lên. Caddy chuyển yêu cầu từ Cloudflare đến Nginx tại `127.0.0.1:18381`. Không ánh xạ cổng 443 lần nữa. Mẫu Nginx riêng này chỉ dùng phía sau Caddy.
- Đặt `TURN_PORT=3479` vì ChatApp dùng 3478. Nhóm bảo mật Oracle `HomeWatch-TURN` và iptables chỉ bổ sung UDP/TCP 3479, TCP 5349 và UDP 49160–49259. Đặt `TURN_BIND_IPV4` bằng địa chỉ IPv4 riêng của card mạng VPS. Giữ cấu hình NAT của Oracle.
- Chạy `docker compose --profile turn ps -a` để xem toàn bộ dịch vụ. Dùng `docker compose --profile turn up -d --no-build --wait --wait-timeout 180` sau khi đã build image và cài đầy đủ Firebase. Cron `/etc/cron.d/homewatch-turn` chạy `deploy/oracle/sync-caddy-turn.sh` hằng ngày để đồng bộ chứng chỉ từ Caddy và khởi động lại Coturn khi chứng chỉ thay đổi.
- Khi kiểm tra TLS API trên VPS, lệnh OpenSSL bên dưới kết nối vào Caddy. Nginx kiểm tra sức khỏe riêng tại cổng 8080 trong container. Truy cập trực tiếp origin ngoài Cloudflare sẽ nhận 403. Khi API chưa chạy, Cloudflare có thể trả 503.

## Cấu hình

| Nơi đặt | Giá trị |
|---|---|
| Cloudflare DNS, A `api` | IPv4 gốc của VPS, **Proxied** |
| Cloudflare DNS, A `turn` | IPv4 gốc của VPS, **DNS only**, phục vụ WebRTC |
| Cloudflare SSL/TLS | **Full (strict)**, bật WebSockets và bỏ qua cache cho host API |
| VPS, `/opt/homewatch/.env` | `DOMAIN=whosecheese.click` và `PUBLIC_IPV4` là IP gốc của VPS |
| Máy build Android, `local.properties` | `HOMEWATCH_API_URL=https://api.whosecheese.click` |

Compose tự thêm `api.` và `turn.`. Dùng IP do nhà cung cấp VPS cấp, vì DNS công khai của API trả về IP Cloudflare. Giữ cổng 3000, 5432 và 6379 trong mạng Docker. Với VPS mới dành riêng cho HomeWatch không chạy Caddy, xem [hướng dẫn cài đặt bằng Nginx và Certbot](../README.md).

Tạo mật khẩu riêng trên VPS theo README, điền `FIREBASE_PROJECT_ID` và `FIREBASE_APP_ID` của ứng dụng Android. Cài service account cùng dự án tại `secrets/firebase.json` trên VPS. Tệp `app/google-services.json` chỉ dùng trên máy build Android. Kiểm tra biến môi trường `HOMEWATCH_API_URL` vì nó được ưu tiên hơn `local.properties`. Build lại APK sau khi thay URL.

## Kiểm tra sau khi khởi động

Chạy trong `/opt/homewatch` trên VPS sau khi cài theo README.

```bash
docker compose config --quiet
docker compose ps -a
docker compose exec -T nginx nginx -t
docker compose exec -T nginx wget -qO- http://127.0.0.1:8080/health
docker compose exec -T postgres psql -U postgres -d homewatch -c 'SELECT name FROM schema_migrations ORDER BY name'
openssl s_client -connect 127.0.0.1:443 -servername api.whosecheese.click \
  -verify_hostname api.whosecheese.click -verify_return_error -brief </dev/null
curl --fail --show-error https://api.whosecheese.click/health
```

Kỳ vọng năm dịch vụ healthy, migrate thoát mã 0, ba migration 001–003 và cả hai lần kiểm tra health trả `{"ok":true}`. Lệnh OpenSSL kiểm tra chứng chỉ Let's Encrypt ngay trên VPS. Truy cập HTTPS trực tiếp vào IP có thể bị Nginx từ chối theo cấu hình chỉ cho phép nguồn Cloudflare.

Nếu Cloudflare trả [525](https://developers.cloudflare.com/support/troubleshooting/http-status-codes/cloudflare-5xx-errors/error-525/), kết nối TLS giữa Cloudflare và máy chủ gốc đã thất bại. Đối chiếu IP gốc của bản ghi A và mọi bản ghi AAAA, dịch vụ giữ cổng 443, firewall, tên SNI, chứng chỉ và chuỗi chứng chỉ. Dùng `docker compose logs --tail 50 nginx api migrate` để kiểm tra khởi động. Giữ Full (strict). Nếu TLS nội bộ đạt nhưng bên ngoài vẫn lỗi, kiểm tra cấu hình định tuyến đến origin trên Cloudflare.

## Dữ liệu

ZIP chứa schema và migration. Volume PostgreSQL mới bắt đầu trống. Nếu cần giữ dữ liệu cũ, hãy [sao lưu và thử khôi phục](BACKEND.md) trước khi chuyển traffic. Dữ liệu Firestore cũ cần kế hoạch chuyển riêng. Không chạy `docker compose down -v` trên VPS đang giữ dữ liệu.

Trước khi mở cho người dùng, thử đăng nhập và ghép nối hai máy, App Check, FCM, WebSocket, GPS và chia sẻ màn hình qua hai mạng khác nhau theo [kịch bản kiểm thử](TESTING.md).
