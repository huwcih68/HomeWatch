# Chia sẻ màn hình

## Vòng đời phiên

1. Phụ huynh chọn thiết bị và chất lượng. API `requestScreen` xác minh liên kết và tạo yêu cầu có thời hạn 90 giây. FCM chỉ thông báo để người dùng mở ứng dụng. Giao diện đọc trạng thái qua `getScreen` bằng tài khoản hiện tại.
2. Người dùng máy con có thể từ chối. Nút **Chọn nội dung chia sẻ** mở hộp thoại hệ thống. Trên thiết bị hỗ trợ, Android cho phép chọn một ứng dụng hoặc cả màn hình. Ứng dụng không lưu Intent cấp quyền. Trên Android 14 trở lên, mỗi lần bắt đầu phải có một lần đồng ý mới.
3. Sau khi Android trả về kết quả đồng ý, `ProjectionService` chạy ở foreground với loại `mediaProjection` và thông báo có nút **Dừng**. Dịch vụ yêu cầu `acceptScreen`, đọc lại phiên từ máy chủ, lấy STUN/TURN qua `getIceServers` rồi mới tạo luồng. Người dùng phải bật thông báo và kênh chia sẻ.
4. Phiên hoạt động tối đa 30 phút. Hai máy theo dõi trạng thái phiên, xác minh với máy chủ mỗi 15 giây và dừng nếu không xác minh được trong 30 giây. Khi hủy liên kết, sự kiện WebSocket hoặc việc mất quyền đọc chấm dứt phiên. Trong lúc mất mạng có thể có độ trễ tối đa khoảng 30 giây trước khi đầu còn lại tự ngắt.
5. Nút dừng cục bộ đóng nguồn video trước khi đợi backend. Cả hai phía dọn renderer, peer, tài nguyên EGL và listener. Máy con dừng capture, giải phóng virtual display qua `ScreenCapturerAndroid` và tắt dịch vụ. Người dùng cũng có thể dừng bằng giao diện hệ thống. Dịch vụ không tự khởi động lại khi tiến trình bị dừng.

## Truyền hình ảnh

- Android dùng `io.github.webrtc-sdk:android:150.7871.10`, bản dựng bên thứ ba của WebRTC. Ứng dụng dùng Unified Plan. Máy con gửi offer với một track video `sendonly`. Máy phụ huynh gửi answer `recvonly`. Ứng dụng từ chối SDP có audio, data channel, hướng truyền khác hoặc nhiều phần media. Không có mã ghi video, cơ chế điều khiển từ xa hay đường truyền âm thanh.
- `sendSignal` gửi qua WSS và nhận ACK. Nếu mất ACK, Android dùng `signalScreen` với cùng ID. Khi nối lại, `listSignals` đọc bù theo `afterSeq`. Máy chủ ràng buộc vai trò và ID bản tin từ `c0` tới `c499` hoặc `p0` tới `p499`. Mỗi bản tin chứa thế hệ ICE để bỏ qua bản tin cũ. Máy con có thể khởi động lại ICE trong thời hạn của phiên nếu mất kết nối. Không dùng lại quyền chiếu màn hình khi tạo phiên mới.
- ICE thử các đường truyền trực tiếp và có thể chuyển qua TURN. DTLS-SRTP bảo vệ luồng video trên cả hai đường truyền. API lưu tạm trong PostgreSQL dữ liệu báo hiệu, bao gồm thông tin kết nối mạng. Khi phiên kết thúc, backend xóa các bản tin. Không ghi SDP, candidate, thông tin xác thực, ảnh hay video vào log ứng dụng.
- Ưu tiên 24 FPS. Mức 360p, 480p, 720p và 1080p lần lượt giới hạn bitrate ở 650, 1.200, 2.500 và 4.500 kbit/s. WebRTC tự điều chỉnh theo băng thông. Kích thước thực tế phụ thuộc tỉ lệ, kích thước nội dung, codec và phần cứng. Màn hình có cạnh dài trên 2.560 pixel được thu nhỏ theo tỉ lệ. Khi xoay, ứng dụng đổi kích thước capture hiện tại. Trên Android 14 trở lên, ứng dụng nhận kích thước vùng chia sẻ từ callback của MediaProjection.
- FPS lấy từ thống kê video. RTT là thời gian khứ hồi của cặp ICE được chọn, không đo được toàn bộ độ trễ từ lúc thu hình đến khi hiển thị. Dấu gạch ngang cho biết chưa có số đo. Android có thể làm đen các vùng được bảo vệ bằng `FLAG_SECURE`. Trình xem sử dụng bề mặt hiển thị bảo mật. Một thiết bị bên ngoài vẫn có thể quay lại nội dung nhìn thấy.

## Kiểm thử

Chạy `gradlew.bat :app:testDebugUnitTest --tests "*ScreenPolicyTest"` để kiểm tra kích thước, chiều xoay và chính sách SDP. Chạy `gradlew.bat :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=vn.edu.course.follow.screen.NativeNegotiationTest` trên máy Android để kiểm tra thư viện gốc tạo offer và answer giữa hai peer cục bộ. Bài kiểm tra này không thu màn hình và không xác nhận kết nối Internet, FCM hay TURN.

Khi đã triển khai backend, dùng hai điện thoại thật và kiểm tra từng trường hợp sau.

| Thao tác | Kết quả cần quan sát |
| --- | --- |
| Phụ huynh yêu cầu khi máy con đang ở nền | Thông báo mới. Dịch vụ chiếu màn hình chưa chạy |
| Từ chối trong ứng dụng, hủy hộp thoại Android hoặc bỏ qua 90 giây | Không phát video. Yêu cầu hết hiệu lực |
| Chấp thuận qua Android khi hai máy dùng Wi-Fi và dữ liệu di động riêng | Hiện thông báo trên máy con và hình ảnh trực tiếp trên máy phụ huynh. Kiểm tra micro, camera không được yêu cầu |
| Thử từng mức chất lượng, đổi hướng, mở toàn màn hình rồi thu nhỏ | Giữ tỉ lệ, FPS và RTT cập nhật khi WebRTC có số liệu |
| Chuyển sang nội dung có FLAG_SECURE | Android che nội dung. Không có cơ chế vượt bảo vệ |
| Thay đổi Wi-Fi hoặc ngắt kết nối ngắn | Kết nối lại khi còn quyền. Quá hạn phải xin phép lại |
| Chặn kết nối trực tiếp trong mạng kiểm thử, cho phép TURN qua TLS | Xác minh có allocation trên coturn và hình ảnh đến máy phụ huynh |
| Dừng từ thông báo, giao diện hệ thống, phía phụ huynh hoặc hủy liên kết | Hình ảnh dừng, dịch vụ và chỉ báo hệ thống biến mất. Không tự phát lại |
| Thử dùng mã phiên cũ, tài khoản khác hoặc chuyển quyền giữa thiết bị | Backend từ chối. Không tạo được kết nối |

## Tài liệu đối chiếu

Xem [MediaProjection của Android](https://developer.android.com/media/grow/media-projection), [loại foreground service](https://developer.android.com/develop/background-work/services/fgs/service-types#media-projection), [WebRTC peer connections](https://webrtc.org/getting-started/peer-connections), [giao diện Android của WebRTC](https://webrtc.googlesource.com/src/+/refs/heads/main/sdk/android/api/org/webrtc/PeerConnection.java) và [dự án đóng gói thư viện](https://github.com/webrtc-sdk/android).
