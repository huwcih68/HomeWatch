# Vận hành HomeWatch trên VPS

Xem [cài đặt từ máy mới](../README.md), [API và giao thức WebSocket](../backend/README.md), [OpenAPI](../backend/openapi.json), [hợp đồng Zod](../backend/src/contract.ts) và [các migration](../backend/migrations/). Luôn chạy từ thư mục gốc của phiên bản đang vận hành.

## Cấu trúc và quyền

| Thành phần | Dữ liệu và vòng đời |
|---|---|
| `users` | UID đã xác minh, vai trò, ngày tạo. Firebase Auth giữ email và mật khẩu. Hủy liên kết xóa hàng UID máy con ở SQL. Tài khoản Auth độc lập |
| `devices`, `device_links` | Một thiết bị theo UID anonymous, một liên kết có hiệu lực, nhiều thiết bị cho mỗi phụ huynh. ID liên kết mới mỗi lần ghép. FID chỉ để nhận push |
| `pairing_requests` | Băm của mã dùng một lần, thay mã cũ của cùng phụ huynh, hết hạn sau 5 phút. Giao dịch chỉ cho một máy nhận |
| `location_history`, `locations` | Khóa ghép liên kết và thời gian, view lấy điểm mới nhất. Chỉ trả 7 ngày gần nhất. Quyền đọc 5 phút, lịch sử phân trang 500 điểm |
| `screen_sessions`, `signaling` | Nhiều nhất một yêu cầu hoặc phiên mở trên mỗi liên kết. Yêu cầu 90 giây, phiên tối đa 30 phút. Xóa tín hiệu khi đóng, xóa thông tin phiên đã đóng sau 24 giờ |
| `audit_logs` | Hoạt động ghép, hủy, bật tắt, đọc GPS và phiên màn hình. Giữ 30 ngày. Vai trò API được ghi thêm và chỉ có thể gọi thủ tục dọn dữ liệu hết hạn |
| Redis | Hạn mức theo UID và thao tác, chống phát lại, online theo heartbeat, cache phiên và Pub/Sub. Không dùng Redis làm bằng chứng duy nhất cho quyền truy cập |

`hw_migrator` sở hữu schema public. `hw_runtime` có quyền trên các bảng cần thiết, không được sửa cấu trúc hoặc lịch sử migration. Chỉ postgres trong container quản trị role. Tệp init chỉ chạy trên volume mới. Để xoay mật khẩu, vào `docker compose exec postgres psql -U postgres -d homewatch`, dùng `\password hw_runtime` hoặc role thích hợp, cập nhật `.env` đồng bộ rồi tạo lại dịch vụ liên quan trong cửa sổ bảo trì. Không in `docker compose config` hay `docker inspect` chứa môi trường vào ticket.

Dùng HTTPS/WSS đến Cloudflare, TLS từ Cloudflare đến Nginx. Đoạn Nginx đến NestJS và SQL/Redis dùng mạng Docker trên cùng máy, không publish cổng nội bộ. Nếu tách máy, thiết lập kênh mã hóa và xác minh chứng chỉ trước khi chuyển. Coturn chạy trực tiếp trên mạng host của Linux, IPv4, UDP relay 49160–49259. Client có thể kết nối UDP/TCP 3478 hoặc TLS/TCP 5349. Cấu hình [Coturn](../deploy/coturn/start.sh) dùng REST secret, quota, cấm đích nội bộ và không bật CLI. Kiểm tra dải IP quản trị, VPN và LAN riêng của VPS, bổ sung chặn đích riêng nếu cần.

## Theo dõi sức khỏe

```bash
docker compose ps -a
docker compose logs --tail 60 api migrate
docker compose exec -T nginx nginx -t
docker compose exec -T postgres pg_isready -U postgres -d homewatch
docker compose exec -T redis redis-cli ping
docker stats --no-stream
```

Theo dõi thời gian đáp ứng, HTTP 401/403/429/503, lỗi dọn dữ liệu, dung lượng volume, bộ nhớ Redis và băng thông. Redis bật AOF, không đẩy nonce cũ ra khi bộ nhớ đầy. Nếu đầy, API có thể từ chối ghi. Giám sát dung lượng thay vì xóa cache tùy tiện. Chính sách `unless-stopped` tự khởi động lại khi tiến trình thoát. Trạng thái unhealthy đơn thuần cần cảnh báo và xử lý.

Định kỳ chạy `python3 deploy/cloudflare.py secrets/nginx`, đồng bộ firewall nhà cung cấp và UFW trước khi bỏ dải cũ. Chạy `docker compose exec -T nginx nginx -t && docker compose exec -T nginx nginx -s reload`. Hook Certbot sao chép chứng chỉ và nạp lại đúng dịch vụ. Restart TURN có thể ngắt phiên relay. Theo dõi hạn cả hai chứng chỉ.

| Triệu chứng | Cách kiểm tra |
|---|---|
| Thiếu địa chỉ máy chủ | Đặt HOMEWATCH_API_URL và build lại APK. Không thêm `/api/v1` vào biến |
| Không tạo được mã | Kiểm tra `/health`, POST `/api/v1/createPairing` và giờ UTC. GET không phải phương thức tạo mã. Thiếu token phải trả 401 |
| 401 hoặc 403 | Đúng project ID, Android App ID, SHA, App Check, quyền IAM đọc Auth, vai trò, liên kết và dải Cloudflare. Không tắt xác thực để thử |
| 409, 412 hoặc 429 | Kiểm tra nonce mới, thời gian, mã ghép nối, phiên cũ hoặc hạn mức. Chờ rồi thử lại |
| 502, 503, 526 | Kiểm tra migration, health, DNS Docker, chứng chỉ origin và Full (strict). Không chuyển Flexible |
| REST tốt nhưng WSS hỏng | Kiểm tra WebSockets, HTTP 101, header Upgrade, timeout, proxy/challenge và đồng hồ. Token không được truyền qua query |
| Không có FCM | Kiểm tra quyền thông báo, đúng FID và API gửi, App Check, IAM và giới hạn nền. `notified=true` chỉ xác nhận API FCM đã nhận lệnh |
| Cùng Wi-Fi được, khác mạng lỗi | Xác nhận TURN DNS-only, cert công khai đúng tên, NAT 1:1, dải UDP relay và secret đồng bộ. Test cả UDP và TLS từ mạng ngoài |

## Sao lưu và khôi phục

1. Tạo dump nhất quán bằng `sh deploy/backup.sh`. Script dùng [pg_dump custom format](https://www.postgresql.org/docs/17/backup-dump.html), bỏ dữ liệu mã ghép, phiên và tín hiệu, kiểm tra danh mục bằng pg_restore trước khi đổi tên tệp. Lưu ý dump **chưa mã hóa**. Dùng ổ mã hóa và mã hóa bản sao trước khi chuyển ra nơi lưu độc lập. Không lưu khóa giải mã cùng backup.
2. Ví dụ cron của root để chạy hằng ngày. Theo dõi mã thoát và thông báo nếu bản sao ngoài máy bị thiếu. Áp dụng thời hạn giữ riêng, ví dụ tối đa 7 ngày, xóa bản cũ sau khi đã kiểm tra bản mới. Không sao lưu Redis để phát lại phiên.

```cron
15 2 * * * cd /opt/homewatch && sh deploy/backup.sh
```

3. Chỉ dùng dump tin cậy, vì phục hồi có thể thực thi SQL. Chuẩn bị cùng role, cùng phiên bản PostgreSQL hoặc phiên bản đích đã kiểm chứng. Chạy `sh deploy/restore.sh ./backups/TEN_TEP.dump`. Script tạo **database riêng** `restore_...`, giữ nguyên database đang phục vụ, đặt thiết bị về trạng thái dừng, xóa FID, mã ghép, quyền xem, phiên và lịch sử hết hạn. Khi lỗi, database thử có thể vẫn tồn tại. Xem xét rồi dọn đúng database thử đó.
4. So sánh dữ liệu, lịch sử thu hồi liên kết và checksum migration. Loại liên kết đã thu hồi sau ngày backup và mọi bản ghi quá hạn. Nếu không thể đối soát, yêu cầu ghép nối lại trước khi mở truy cập. Ngừng ingress và API. Dùng `docker compose exec postgres psql -U postgres -d postgres` để đổi tên database khi không còn kết nối. Thay tên mẫu bằng tên thực đã kiểm tra.

```sql
ALTER DATABASE homewatch RENAME TO homewatch_before_restore;
ALTER DATABASE restore_YYYYMMDD_HHMMSS_PID RENAME TO homewatch;
```

5. Chạy migration của đúng release, chỉ bật API để kiểm tra rồi mở Nginx. Giữ Redis chống replay nếu còn nguyên. Nếu mất Redis, chờ ít nhất 250 giây khi ingress đóng. Buộc cả hai máy đồng bộ lại. Thử thu hồi quyền và xác nhận máy con không tự chia sẻ. Bảo vệ và xóa bản cũ theo lịch sau khi nghiệm thu. Thử phục hồi định kỳ, ghi thời gian và mức mất dữ liệu chấp nhận được.

## Cập nhật và quay lui

1. Lưu phiên bản source, image tag/digest, cấu hình và backup hiện tại. Giữ bí mật riêng. Chọn `RELEASE` duy nhất trong `.env`, ví dụ số phiên bản hoặc Git SHA. Giữ cùng tên project Compose và volume. Thử `sh deploy/test.sh` ở môi trường biệt lập. Không sửa nội dung migration đã áp dụng.
2. Ưu tiên thay đổi schema tương thích ngược. Chạy lần lượt và dừng ngay nếu có lỗi.

```bash
set -e
docker compose config --quiet
docker compose build --pull api
sh deploy/backup.sh
docker compose stop nginx api
docker compose run --rm --no-deps migrate
docker compose up -d --no-build --wait --wait-timeout 180
docker compose ps -a
```

3. Kiểm tra `/health`, tạo và nhận mã thử, WSS và quyết định dừng trên thiết bị. Nếu chỉ lỗi ứng dụng và schema còn tương thích, khôi phục source và tag `RELEASE` trước, dùng `docker compose up -d --no-build --wait`. Nếu schema không tương thích, giữ ingress đóng và khôi phục dump theo quy trình trên trước khi dùng bản cũ. Tính đến các ghi mới sau backup và không phục hồi quyền đã bị thu hồi. Không dùng `down -v` trên máy thật.
4. Khi nâng major PostgreSQL, dùng quy trình pg_upgrade hoặc dump/restore đã thử. Tránh tự động cập nhật major hoặc xóa image đang dùng để rollback.
