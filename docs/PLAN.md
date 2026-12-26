# Kế hoạch triển khai Follow

Một APK, một Activity, vai trò do nhà cung cấp Firebase Auth xác định. Phụ huynh dùng email và mật khẩu. Thiết bị con dùng tài khoản ẩn danh và chỉ ghép nối khi người dùng xác nhận. Mỗi thiết bị con có tối đa một liên kết. Quyền chia sẻ GPS và quyền ghi màn hình được cấp riêng trên máy con.

| Giai đoạn | Thành phần | Kiểm tra |
|---|---|---|
| 1 | Gradle, Compose, Hilt, cấu hình Firebase theo biến thể | Phân giải thư viện, mở ứng dụng khi thiếu cấu hình |
| 2 | domain, data, presentation, ui, backend NestJS | Xác thực, mã một lần, tranh chấp ghép nối, thu hồi |
| 3 | location, dịch vụ vị trí, MapLibre và OpenStreetMap | Quyền, mất mạng, độ mới và lọc ngày |
| 4 | screen, FCM, phiên, ICE | Đồng ý, từ chối, dừng, xoay, hết hạn |
| 5 | Giao diện tiếng Việt, chủ đề, trạng thái | Kích thước, tương phản, lỗi và dữ liệu trống |
| 6 | Kiểm thử Android, PostgreSQL, Redis, HTTPS/WSS và hai máy thực | Ghi nhận riêng từng kết quả, kiểm tra quyền theo STRIDE và MASVS |
| 7 | README, hướng dẫn cấu hình, APK | Kiểm tra manifest và cài bản debug |

Compose gọi ViewModel, repository và client HTTPS/WSS. Dịch vụ tiền cảnh quản lý thu thập. NestJS xác định danh tính từ Firebase Auth và App Check, kiểm tra liên kết trong PostgreSQL và cấp ICE ngắn hạn. Redis giữ trạng thái tạm thời. Video WebRTC đi trực tiếp hoặc qua TURN. Xem [biên bản kiểm thử](TESTING.md) để biết phạm vi đã xác nhận.
