# Bảo mật và quyền riêng tư

## Phạm vi và ranh giới tin cậy

Tài sản cần bảo vệ gồm tài khoản, liên kết gia đình, danh tính cài đặt FCM, tọa độ, lịch sử, mã ghép, SDP/ICE, quyền MediaProjection, nội dung hiển thị và bí mật TURN. Trình quét QR của Google chỉ trả kết quả cho ứng dụng. Người dùng tự chọn điện thoại của con, kiểm tra nguồn mã và bấm xác nhận. Liên kết chỉ cho phép phụ huynh xin xem màn hình. Mỗi phiên phải có quyết định mới trên máy con.

Thiết bị Android, Firebase Auth, App Check, NestJS, PostgreSQL, Redis, Cloudflare, FCM và máy chủ coturn có ranh giới riêng. Client có thể bị chỉnh sửa. Firebase Admin SDK xác định UID và nhà cung cấp đăng nhập từ token đã xác thực. Backend không thể tự chứng minh người cầm máy là phụ huynh hợp pháp, cũng không thể chứng minh một tọa độ phản ánh vị trí thực. Chỉ ghép nối với người quen đã xác minh và có sự đồng ý thích hợp.

MapLibre tải style, chữ, biểu tượng và tile qua HTTPS. Nhà cung cấp bản đồ thấy địa chỉ IP và vùng được xem. Dữ liệu nền trong bộ nhớ đệm có thể tiết lộ khu vực đã truy cập. Marker và đường đi được tạo cục bộ. Không đưa tọa độ GPS, UID hay mã ghép nối vào URL style, nhật ký hoặc báo cáo lỗi. Geocoder của Android có thể gửi tọa độ cho dịch vụ tra địa chỉ. Khi đổi nguồn, kiểm tra cả các miền phụ thuộc được liệt kê trong style và TileJSON.

## Phân tích STRIDE

| Nhóm | Tình huống | Biện pháp trong mã | Rủi ro còn lại và kiểm thử cần làm |
|---|---|---|---|
| S · Giả mạo | Đổi UID, giả thiết bị con, quét nhầm mã | Auth theo provider, App Check, xác nhận trên máy con, mã ngẫu nhiên hết hạn sau 5 phút | Mã bị nhìn trộm có thể bị dùng trước. Thử hai máy nhập cùng mã, kiểm tra tên máy rồi hủy liên kết lạ |
| T · Sửa đổi | Ghi tọa độ cho máy khác, sửa tín hiệu, phát lại phiên | Transaction, ràng buộc UID và linkId, thời gian GPS tăng, bản tin chỉ tạo mới, lọc SDP và thế hệ ICE | Thiết bị đã bị kiểm soát có thể giả vị trí. Kiểm tra phát lại dữ liệu của liên kết cũ |
| R · Chối bỏ | Tranh chấp ai mở bản đồ hoặc bắt đầu xem | Backend ghi thời gian, chủ thể, hành động, thiết bị và phiên. Client không có quyền sửa log | Quản trị viên có đặc quyền vẫn có thể thay đổi dữ liệu. Tách quyền vận hành, giám sát truy cập VPS và sao lưu mã hóa |
| I · Lộ dữ liệu | Truy vấn chéo, sao lưu, màn hình gần đây, lộ TURN | Kiểm tra UID và liên kết trong SQL, quyền GPS 5 phút, client giữ điểm trong RAM, AES-GCM với Android Keystore cho ID máy đã chọn, FLAG_SECURE, TLS, DTLS-SRTP, tệp bí mật ngoài Git | SDP/ICE và relay có thể lộ địa chỉ mạng. Người xem có thể dùng máy khác quay lại. Xác nhận vòng đời TTL và nhật ký hạ tầng |
| D · Từ chối dịch vụ | Spam yêu cầu, chi phí đọc ghi, làm đầy bộ đệm | Hạn mức theo UID và thiết bị, tối đa 500 bản tin mỗi bên, giới hạn payload, hạn mức Nginx và Redis, timeout, backoff | Tạo nhiều UID vẫn tiêu tốn tài nguyên. Cấu hình quota và giám sát ngân sách, kiểm thử khi mạng chập chờn |
| E · Leo thang quyền | Kích hoạt capture qua push, khởi động service từ ngoài, quyền sau hủy liên kết | Các service không export, PendingIntent bất biến, không nhận quyền từ extras của Activity, chỉ nhận kết quả MediaProjection của hệ thống, kiểm tra lại phiên máy chủ | Đường truyền đã thiết lập có thể trễ đến khoảng 30 giây nếu mất kênh xác minh. Kiểm tra dừng từ hệ thống, hủy liên kết và khóa máy |

## Đối chiếu OWASP MASVS

Đây là đánh giá thiết kế và mã, chưa phải chứng nhận tuân thủ hay kiểm thử xâm nhập độc lập.

| Nhóm | Kiểm soát và bằng chứng cần đối chiếu |
|---|---|
| STORAGE | Tắt sao lưu và chuyển dữ liệu. Không lưu ảnh, video, mã ghép hoặc lịch sử trong kho cục bộ của ứng dụng. Kiểm tra dữ liệu riêng do SDK quản lý và log trên máy thật |
| CRYPTO | Khóa AES của SelectionStore do Android Keystore quản lý, IV ngẫu nhiên, UID làm AAD. Thử giải mã với tài khoản khác. TURN dùng cơ chế tương thích coturn, bí mật chỉ đặt ở máy chủ |
| AUTH | Firebase Auth, App Check, nonce theo UID, mã một lần, API và WebSocket kiểm tra liên kết. Kiểm thử tài khoản không liên quan, tài khoản đã bị thu hồi và thiết bị đăng nhập lại |
| NETWORK | Tắt cleartext HTTP. Firebase dùng TLS. WebRTC dùng DTLS-SRTP qua ICE. STUN và TURN UDP có thể để lộ siêu dữ liệu kết nối. Xác minh chứng chỉ TURN/TLS và kết nối qua hai mạng |
| PLATFORM | Kiểm tra manifest đã hợp nhất, quyền runtime, notification channel, dịch vụ tiền cảnh, cờ cửa sổ bảo mật. Không khai báo quyền camera, micro, SMS, accessibility hoặc vị trí nền |
| CODE | Khóa phiên bản, kiểm tra dependency, kiểm tra dữ liệu đầu vào, giới hạn thời gian và kích thước. Chạy unit test, Android lint và thử bản release có R8 |
| RESILIENCE | Play Integrity cho release. Provider Debug chỉ thuộc debug. Kiểm tra enforcement trên Firebase, SHA-256 khóa ký, bản cài từ kênh phân phối thật |
| PRIVACY | Chia sẻ chủ động, nút dừng và hủy liên kết ở máy con. FCM chỉ chuyển ID phiên. Không tích hợp Analytics. Kiểm tra quyền xóa, thời hạn lưu, thông báo riêng tư và nghĩa vụ với trẻ em trước khi phát hành |

## Khi thu hồi quyền

1. Dừng chia sẻ ngay trên thiết bị. Nếu có mạng, hủy liên kết và kiểm tra quyền xem đã biến mất trên máy còn lại.
2. Nếu lộ tài khoản, thu hồi phiên Firebase Auth, thay mật khẩu, khóa tài khoản nghi ngờ và xóa liên kết bị ảnh hưởng qua backend đáng tin cậy. Việc thu hồi refresh token không lập tức vô hiệu hóa mọi ID token đã phát hành.
3. Nếu lộ bí mật TURN, thay bí mật trong `.env`, tạo lại cả `api` và `coturn`. Nếu lộ mã App Check debug, xóa mã khỏi Console. Không đưa token, SDP, tọa độ, FID hoặc ảnh màn hình vào báo lỗi.
4. Kiểm tra lịch sử truy cập và các tác vụ dọn dẹp. Khi thiết bị ngoại tuyến, chỉ thao tác dừng cục bộ có hiệu lực tức thì. Chờ máy chủ xác nhận trước khi coi liên kết đã bị xóa.

Nguồn đối chiếu gồm [OWASP MASVS](https://mas.owasp.org/MASVS/), [Android Keystore](https://developer.android.com/privacy-and-security/keystore), [MediaProjection](https://developer.android.com/media/grow/media-projection), [loại dịch vụ tiền cảnh](https://developer.android.com/develop/background-work/services/fgs/service-types), [App Check trên máy chủ riêng](https://firebase.google.com/docs/app-check/custom-resource-backend) và [xác minh token đã thu hồi](https://firebase.google.com/docs/auth/admin/manage-sessions).

## Giới hạn khi vận hành

- Nginx đối chiếu IP nguồn với dải mạng Cloudflare trước khi dùng header địa chỉ khách. Cloudflare giải mã TLS ở biên. Không bật ghi body, header, query, trace chi tiết hoặc cache cho API. Dải IP chỉ xác nhận kết nối từ hạ tầng Cloudflare. Có thể bổ sung Authenticated Origin Pulls bằng chứng chỉ riêng của zone.
- Xác thực tại handshake, kiểm tra lại định kỳ và kiểm tra liên kết trước khi gửi SDP/ICE. Redis giữ ID yêu cầu 250 giây, thời gian chấp nhận lệch 120 giây. Nonce ngăn gửi lại cùng yêu cầu. Người lấy được cả hai bearer token vẫn có thể tạo yêu cầu mới trong thời gian token hợp lệ. Thu hồi tài khoản nghi ngờ và token App Check debug. Mất dữ liệu Redis có thể làm mất dấu nonce cũ. Nếu phải phục hồi Redis từ đầu, đóng ingress ít nhất 250 giây.
- Máy chủ không nhận khung hình. PostgreSQL lưu tọa độ, FID và SDP/ICE tạm thời. Mã hóa ổ VPS, giới hạn người có quyền Docker và mã hóa bản sao lưu bên ngoài máy. Script sao lưu loại bỏ mã ghép, phiên màn hình và tín hiệu. Không khôi phục liên kết đã bị thu hồi sau thời điểm sao lưu.
- TURN hoạt động trực tiếp và để lộ IP VPS khi dùng chung máy. Ngoài giới hạn allocation, đặt cảnh báo băng thông và giới hạn tại nhà cung cấp. Khóa cấp cho phiên chỉ hết hạn theo thời gian, việc đóng phiên không thể thu hồi ngay bản sao khóa đã cấp. Đầu cuối phải đóng peer ngay khi dừng.
