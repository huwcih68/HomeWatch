# Kiểm thử chuyển backend HomeWatch

Ngày 26/12/2026. Dùng Windows, Docker Desktop với Linux containers, WSL Ubuntu, Android SDK 37 và máy ảo Android 17. Không deploy VPS, không thay đổi dự án Firebase thật và không chạy kiểm thử trên dữ liệu người dùng.

| Hạng mục | Kết quả cục bộ | Giới hạn |
|---|---|---|
| NestJS, PostgreSQL 17 và Redis 7.4 | 10/10 đạt trong Docker, gồm 3 unit và 7 integration. Migration áp dụng lặp lại, tài khoản runtime tách khỏi tài khoản quản lý schema | HTTP, WebSocket và cơ sở dữ liệu thật trong mạng thử. Phần xác minh danh tính bên ngoài và gửi FCM dùng đối tượng thay thế chỉ trong test |
| Phân quyền | Kiểm tra sai vai trò, UID ngoài liên kết, gửi thêm trường, mã hết hạn, hai máy tranh cùng mã, nonce trùng, hạn mức, thời gian cũ, sai App Check, WebSocket khác origin, mất quyền sau khi hủy và ghép lại | Chưa kiểm toán độc lập hoặc đo tải lớn |
| Chia sẻ | Từ chối GPS trước khi bật, cấp và hết quyền xem, thứ tự mẫu, lịch sử và audit. Từ chối ICE trước khi chấp nhận, chuyển tín hiệu tới đúng bên, ACK, đọc bù và dọn phiên | Không thu GPS hoặc ảnh từ người dùng. Dữ liệu kiểm thử chỉ nằm trong bộ test |
| Docker Compose | Năm dịch vụ healthy. Migration 001–003 thoát mã 0. Kiểm tra cú pháp Nginx đạt. Health trả 200, OpenAPI và Swagger trả 200 trên mạng nội bộ | Dùng tên miền, chứng chỉ và tệp nhận diện cục bộ cho kiểm tra khởi động. Không xác minh được IAM bằng cách này |
| HTTPS và WSS qua Nginx | Nguồn ngoài danh sách bị chặn 403. Khi cho phép đúng IP container thử, health 200, docs công khai 404, query 400, tạo mã và nâng cấp WebSocket thiếu token đều 401 | Chỉ thêm IP vào bản cấu hình thử, không qua Cloudflare thật |
| Coturn 4.7.0 | STUN trả địa chỉ. `turnutils_uclient` gửi và nhận 3/3 gói qua UDP 3478 và 3/3 qua TLS/TCP 5349 với một `turnutils_peer` riêng. Đã sửa dải chặn IPv6 ban đầu gây 403 cho IPv4 | Mạng Docker riêng, chứng chỉ thử. Chưa đo NAT, độ trễ, băng thông hoặc xác thực chuỗi chứng chỉ công khai |
| Sao lưu | Tạo dump, đọc danh mục và khôi phục vào database mới thành công. Xác nhận runtime đọc được cấu trúc sau restore | Database chưa có liên kết thật. Chưa thử khôi phục lượng dữ liệu lớn hoặc chuyển tên DB đang phục vụ |
| Android | 29/29 JVM đạt, gồm 4 kiểm thử HTTPS/WSS cục bộ. Assemble debug, androidTest và release R8 thành công. Lint debug có 0 lỗi, 8 cảnh báo về phiên bản thư viện | Release chưa ký. Build ở máy này chưa đặt HOMEWATCH_API_URL |
| Máy ảo | Dùng applicationId thử riêng và không chép cấu hình Firebase. Hai ca giao diện ban đầu lỗi khi AVD ngủ. Chạy lại với màn hình bật, 5 ca đạt gồm màn hình vào, quyền, Keystore, MapLibre và thương lượng WebRTC video-only. Ca cần Firebase bị bỏ qua theo điều kiện | Không cài đè ứng dụng người dùng. Hai peer cùng máy ảo, không mở MediaProjection hay truyền video qua Internet |

## Cách chạy lại

1. Trên Linux có Docker Compose v2 và OpenSSL, từ thư mục gốc chạy `sh deploy/test.sh`. Script tạo project tên ngẫu nhiên, không publish cổng, PostgreSQL và Redis dùng tmpfs. Bộ test tự dọn project sau khi thoát. Không dùng thông tin kết nối cơ sở dữ liệu đang hoạt động để làm test.
2. Với Node.js 24, chạy `npm --prefix backend ci`, `npm --prefix backend test` và `npm --prefix backend audit --omit=dev`. Xem [giao thức và chạy integration thủ công](../backend/README.md).
3. Trên Windows chạy `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease`. Xem báo cáo trong `app/build/reports/`. Đối chiếu thư viện và manifest trước khi ký.
4. Chỉ dùng máy ảo hoặc máy thử không có dữ liệu người dùng. Bật và giữ màn hình sáng, chạy `.\gradlew.bat :app:connectedDebugAndroidTest`. Công cụ có thể gỡ APK thử khi kết thúc. Bài khởi tạo client Firebase cần `app/google-services.json`. Các ca kiểm tra thiếu cấu hình và Keystore dùng biến thể phù hợp khi không có tệp này.
5. Chạy kiểm tra [sao lưu và phục hồi](BACKEND.md) trên staging, xác minh lại quyền cũ không sống lại và kiểm tra vòng đời khóa sau khi thay chứng chỉ.

## Điều kiện trước khi đưa dữ liệu thật vào

- Xác nhận DNS, chứng chỉ công khai đúng tên, Full (strict), WebSocket 101, không truy cập được origin trực tiếp ngoài Cloudflare và không thể đến PostgreSQL, Redis hoặc API nội bộ từ Internet.
- Đăng nhập trên hai điện thoại có Google Play services, thử token đã thu hồi, App Check không hợp lệ, hai gia đình khác nhau, ghép lại và nhận FCM khi chạy nền. Kiểm tra IAM gửi thông báo và tra cứu người dùng thật.
- Chạy [các ca vị trí](GPS.md) và [chia sẻ màn hình](SCREEN.md) trên Wi-Fi và mạng di động. Xác minh từ chối, dừng, mất kết nối, FLAG_SECURE, thu hồi, đổi mạng và bắt buộc relay trong mạng thử.
- Kiểm tra retention, giám sát tài nguyên, chi phí băng thông và khôi phục trước khi phát hành. Không ghi token, tọa độ, SDP, FID, mã ghép hoặc ảnh màn hình vào báo cáo.
