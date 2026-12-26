# API và kiểm thử backend

Dùng Node.js 22 trở lên. Môi trường Docker chạy Node.js 24. Từ thư mục `backend`, chạy `npm ci`, `npm run build`, sau đó `npm test`. Lệnh build biên dịch TypeScript và tạo lại [openapi.json](openapi.json) từ cùng schema Zod đang kiểm tra dữ liệu vào và ra.

## Vận hành

- `npm run migrate` dùng `DATABASE_URL` của tài khoản quản lý schema. Tạo các vai trò PostgreSQL trước khi chạy. Migration 002 cấp quyền cho `hw_runtime` nếu vai trò tồn tại. Mỗi lần thay đổi schema, thêm migration SQL có số thứ tự mới. Công cụ khóa quá trình nâng cấp bằng advisory lock, kiểm tra checksum và rollback nếu lỗi.
- `npm start` dùng `DATABASE_URL` của tài khoản runtime, `REDIS_URL`, `FIREBASE_PROJECT_ID`, `FIREBASE_APP_ID`, `GOOGLE_APPLICATION_CREDENTIALS`, `TURN_HOST`, `TURN_SECRET` và tùy chọn `PORT` (mặc định 3000). Đường dẫn ADC trỏ tới JSON service account có khóa RSA, cùng dự án Firebase. Chỉ gắn tệp ở chế độ đọc. Tài khoản này cần quyền tra cứu người dùng cho bước kiểm tra thu hồi token và quyền gửi FCM.
- Chỉ mở HTTPS và WSS qua reverse proxy. Không công khai cổng 3000, PostgreSQL hoặc Redis. `GET /health` xác minh kết nối SQL và Redis. Đường dẫn nội bộ `/docs/` phục vụ Swagger UI, `/openapi.json` trả đặc tả máy đọc được. Không dán token thật vào giao diện công khai.
- Dùng NTP trên VPS. Đặt cảnh báo cho lỗi xác thực tăng đột biến, dung lượng Redis, lỗi định kỳ `Retention job failed` và dung lượng PostgreSQL. Quyền xem và thời hạn phiên được kiểm tra trực tiếp trước mỗi thao tác. Tiến trình dọn chạy 30 giây một lần, xóa điểm GPS sau 7 ngày, phiên đã đóng sau 24 giờ và audit sau 30 ngày. Hủy liên kết xóa luôn tọa độ, lịch sử, phiên và tín hiệu liên quan trong một giao dịch. Bản sao lưu của VPS cần lịch xóa riêng.

## Giao thức

Mọi POST đến `/api/v1/{action}` và kết nối `/api/v1/events` yêu cầu `Authorization: Bearer <Firebase ID token>`, `X-Firebase-AppCheck`, `X-Request-Id` là UUID v4 chưa dùng và `X-Request-Time` tính bằng mili giây Unix. Máy chủ cho phép sai lệch tối đa 120 giây. Redis giữ nonce theo UID trong 250 giây. Khi thử lại, tạo nonce mới. Không đưa token vào URL. Vai trò được suy từ nhà cung cấp Firebase đã xác minh, với email/mật khẩu cho phụ huynh và anonymous cho máy con.

WebSocket chuẩn gửi JSON UTF-8. Máy chủ gắn kết nối với UID đã xác thực, kiểm tra lại danh tính mỗi phút và ngắt kết nối khi token hết hạn. Không có lệnh tham gia phòng bằng ID tùy ý.

| Loại bản tin | Hành vi |
|---|---|
| `ready` | Đã kết nối. Đọc lại dữ liệu qua REST |
| `devices`, `location` | Có `deviceId`. Gọi lại `listDevices` hoặc `getLocation` nếu đang mở bản đồ |
| `screen` | Có `deviceId` và `sessionId`. Xác minh lại bằng `getScreen` |
| `signal` | Có `sessionId`, `deviceId`, `message` gồm `messageId`, `seq`, `senderId`, `type`, `data`. Chỉ bên đối diện nhận |
| `sendSignal` | Client gửi `requestId`, `requestTime` dạng số và `data` cùng cấu trúc body của `signalScreen` |
| `ack` | Phản hồi cùng `requestId` và `ok` kiểu boolean |

Khi mất ACK, gửi lại qua REST với cùng `messageId`, loại và nội dung. Máy chủ chấp nhận bản lặp giống hệt và từ chối sửa nội dung. Khi kết nối lại, gọi `listSignals` với `afterSeq` của lần đọc REST gần nhất và loại trùng theo `messageId`. Redis Pub/Sub chỉ gửi ID, người nhận và số thứ tự. Máy chủ kiểm tra lại liên kết và sự đồng ý trong PostgreSQL trước khi chuyển SDP/ICE. Dữ liệu được phép gồm một luồng video DTLS-SRTP một chiều và ICE của luồng đó. Không lưu hình ảnh hoặc âm thanh.

## Kiểm thử tích hợp

Chỉ chạy trên PostgreSQL và Redis thử nghiệm biệt lập. Bộ kiểm thử thực thi migration và tiến trình dọn dữ liệu. Tên cơ sở dữ liệu phải kết thúc bằng `_test`. Máy chủ chấp nhận cho kiểm thử gồm loopback và các tên dịch vụ Docker `postgres`, `db`, `redis`.

1. Cấu hình `TEST_DATABASE_URL` của người sở hữu schema, `TEST_RUNTIME_DATABASE_URL` của vai trò runtime và `TEST_REDIS_URL` trong môi trường. Nếu thiếu URL runtime, test dùng tài khoản quản lý schema cho cả hai vai trò.
2. Chạy `npm run test:integration`. Có thể dùng `node --test test/integration.cjs` sau build. Bộ kiểm thử khởi động Nest trên cổng loopback ngẫu nhiên và giao tiếp qua HTTP, WebSocket, PostgreSQL và Redis thật. Chỉ thay xác minh Firebase và việc gửi FCM bằng đối tượng kiểm thử, trong mã test. Tiến trình sản xuất không có cờ bỏ xác thực.
3. Xác minh riêng trên staging với token thật, đủ quyền IAM, mạng di động, hai điện thoại, thông báo FCM và TURN relay. Không coi các kết quả kiểm thử cục bộ là bằng chứng xác nhận các dịch vụ đó.

Tài liệu tham khảo gồm [xác minh thu hồi ID token](https://firebase.google.com/docs/auth/admin/manage-sessions), [App Check cho API riêng](https://firebase.google.com/docs/app-check/custom-resource-backend), [giao dịch node-postgres](https://node-postgres.com/features/transactions) và [Redis SET NX EX](https://redis.io/docs/latest/commands/set/).
