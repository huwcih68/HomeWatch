# Chia sẻ vị trí

## Khởi tạo trên hai điện thoại

1. Bản đồ dùng MapLibre Native 13.8.1 và tile vector OpenStreetMap do OpenFreeMap phân phối. Dùng cấu hình sẵn trong [MapSource](../app/src/main/java/vn/edu/course/follow/location/MapGeometry.kt) hoặc làm theo [cách đổi nguồn](../README.md#3-bản-đồ-openstreetmap-với-maplibre-native). Không cần khóa dịch vụ bản đồ hoặc thông tin thanh toán.
2. Cài cùng một bản APK trên hai máy. Bật Internet, kiểm tra máy phụ huynh truy cập được `https://tiles.openfreemap.org` qua HTTPS. Cả máy con và máy phụ huynh vẫn cần Google Play services cho các dịch vụ khác.
3. Chạy [backend VPS](../README.md), kiểm tra HTTPS, WSS, Firebase Authentication và App Check trên cả hai máy. Hai bản APK phải dùng cùng `HOMEWATCH_API_URL`.
4. Ghép nối hai thiết bị. Trên máy con, cho phép thông báo, bật dịch vụ vị trí, chọn **Chia sẻ vị trí** và đồng ý quyền chỉ khi dùng ứng dụng. Android 12 trở lên cho phép chọn vị trí gần đúng. Dùng nút dừng trên màn hình hoặc thông báo để thu hồi việc chia sẻ bất cứ lúc nào.
5. Trên máy phụ huynh, chọn thiết bị rồi mở **Vị trí**. Trong **Lịch sử**, chọn ngày theo múi giờ điện thoại phụ huynh. Chạm một điểm để xem địa chỉ hoặc chọn **Xem toàn tuyến**. Dùng **Cập nhật** để tải lại lịch sử trong ngày.

## Dữ liệu và giới hạn

- Máy con chỉ bắt đầu dịch vụ từ giao diện đang hiển thị, với quyền vị trí và thông báo. Dịch vụ chạy ở chế độ `START_NOT_STICKY`, không tự bật khi khởi động máy và không yêu cầu quyền vị trí nền. Khi hệ điều hành kết thúc tiến trình, người dùng cần bắt đầu lại. Nếu không gửi được thông báo dừng đến máy chủ, trạng thái trực tuyến sẽ hết hạn.
- Mỗi lần bắt đầu gắn với `linkId` của lần ghép hiện tại. Dịch vụ xác thực lại qua heartbeat trước khi lấy vị trí, sau khi khôi phục mạng và định kỳ khoảng 45 giây. Máy chủ kiểm tra lại liên kết và trạng thái chia sẻ khi nhận từng mẫu. Khi mất mạng, ứng dụng tạm ngừng lấy mẫu và xóa điểm đang chờ trong bộ nhớ. Hành trình có thể bị gián đoạn.
- Fused Location Provider yêu cầu chu kỳ 15 giây khi di chuyển và 60 giây khi đứng yên hơn 2 phút hoặc chỉ có quyền gần đúng. Thời gian thực tế tùy phần cứng, hệ điều hành và tín hiệu. Điểm quá 90 giây, thời gian tương lai, sai số không hợp lệ hoặc sai số trên 300 m khi được cấp vị trí chính xác sẽ bị loại. Khi chỉ có quyền gần đúng, sai số tối đa là 5 km.
- Máy phụ huynh mở quyền xem 5 phút qua `openLocation` và gia hạn sau 4 phút khi màn hình còn hoạt động. Mỗi lần mở được ghi nhật ký. WebSocket báo thay đổi, ứng dụng đọc lại `getLocation` khi có sự kiện và định kỳ khi đang xem. Nhãn **Vị trí hiện tại** yêu cầu điểm mới trong 90 giây, máy con trực tuyến, trạng thái chia sẻ hợp lệ và được máy chủ xác nhận. Dữ liệu bộ nhớ tạm chỉ được ghi là lần cuối.
- Lịch sử lọc theo `linkId` và khoảng từ nửa đêm đến trước nửa đêm kế tiếp. Truy vấn tăng dần theo `capturedAt`, 500 điểm mỗi trang. Đường nối chỉ biểu diễn thứ tự mẫu, không suy đoán đường phố thực tế. Bỏ nối qua điểm có sai số trên 150 m hoặc khoảng trống dài hơn 5 phút.
- API chỉ trả các mẫu trong 7 ngày gần nhất. Tác vụ dọn PostgreSQL chạy mỗi 30 giây, có thể trễ khi máy chủ gặp sự cố. OpenFreeMap nhận địa chỉ IP và yêu cầu tile tương ứng với vùng đang xem. Marker, vùng sai số và đường đi là các lớp GeoJSON trong bộ nhớ máy phụ huynh, không gửi UID hoặc danh sách điểm GPS cho máy chủ tile. Dịch vụ Geocoder của hệ điều hành có thể xử lý tọa độ để tra cứu địa chỉ. Ứng dụng không ghi địa chỉ lên backend. Trên Android 13 trở lên dùng callback bất đồng bộ, các bản cũ dùng API tương thích trên luồng I/O. Địa chỉ tùy nhà cung cấp và có thể thiếu hoặc sai.

## Hiển thị và lưu lượng

- Dùng Liberty khi sáng và Dark khi tối. Luôn hiển thị liên kết OpenFreeMap, OpenMapTiles và OpenStreetMap ngay bên dưới bản đồ. Không gọi trực tiếp máy chủ tile công cộng của OpenStreetMap. Dịch vụ OpenFreeMap cộng đồng không cam kết thời gian hoạt động.
- Kéo bằng một ngón, thu phóng hoặc xoay bằng hai ngón. Khi thao tác thủ công, bản đồ dừng tự bám theo. **Về vị trí thiết bị** bật lại chế độ bám theo. Chấm xanh biểu thị vị trí trực tiếp, chấm màu hổ phách biểu thị lần cuối, vùng mờ cho biết bán kính sai số tính bằng mét. Trong lịch sử, chấm đánh dấu điểm được chọn. Dùng **Xem toàn tuyến** để vừa khung và **Về điểm đã chọn** để xem chi tiết.
- MapView chỉ tồn tại khi có tọa độ hợp lệ ở trang vị trí. Giới hạn 30 khung hình/giây, không tải trước lớp zoom phụ, dùng bộ nhớ đệm của MapLibre. Dữ liệu nền được lưu tạm có thể cho biết vùng đã xem. Không tải toàn tuyến vào bộ nhớ đệm ngoại tuyến. Việc chuyển điểm không tạo lại MapView. Ứng dụng tính đường đi ngoài luồng giao diện.
- Nếu mất mạng hoặc gặp lỗi style, giữ thông tin điểm khi phiên xem còn cho phép, hiện trạng thái lỗi và cho phép tải lại. Khi hết quyền, dữ liệu của máy đã chọn phải được gỡ khỏi giao diện. Điểm ngoài giới hạn vĩ độ Web Mercator vẫn hiển thị tọa độ dạng chữ.

## Kiểm thử

Bộ kiểm thử Android mặc định dùng style cục bộ và tọa độ chỉ nằm trong mã kiểm thử. Để kiểm tra cả hai style thật, chạy riêng lệnh sau từ thư mục gốc khi máy thử đã khởi động xong và có Internet.

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=vn.edu.course.follow.location.MapSurfaceTest" "-Pandroid.testInstrumentationRunnerArguments.openFreeMap=true"
```

Thử nghiệm này không cần tài khoản Firebase. Không dùng máy chứa dữ liệu thật vì Gradle có thể gỡ ứng dụng sau khi kiểm thử.

Chạy `.\gradlew.bat :app:testDebugUnitTest --tests "vn.edu.course.follow.location.*"` để kiểm tra giới hạn tọa độ, tuổi điểm, chia đoạn, múi giờ Việt Nam và chuyển giờ mùa hè.

Các bước sau cần thực hiện trên hai máy có Google Play services và Firebase thật. Đây là kịch bản kiểm thử, không phải kết quả đo.

| Tình huống | Kết quả cần kiểm tra |
| --- | --- |
| Sáng và tối, kéo bản đồ trong trang cuộn, xoay và chụm hai ngón | Nền đổi đúng, ghi công đọc được, marker vẫn cập nhật nhưng khung nhìn chỉ bám lại khi chọn nút đưa về vị trí |
| Mất Internet ở máy phụ huynh, chặn miền tile trên mạng thử rồi khôi phục | Hiện trạng thái lỗi, vẫn xem được thông tin điểm khi còn quyền, tải lại được nền |
| Hai máy ở hai mạng khác nhau, máy con khóa màn hình | Thông báo hiển thị, phụ huynh nhận cập nhật mới, sai số và thời gian chính xác |
| Từ chối quyền hoặc tắt thông báo | Không bắt đầu lấy mẫu, có hướng dẫn mở cài đặt |
| Chọn vị trí gần đúng | Hiện sai số và nhãn gần đúng, không tự yêu cầu nâng quyền |
| Tắt rồi bật dịch vụ vị trí hoặc mạng khi đang chia sẻ | Không tiếp tục ghi điểm cũ, nhận điểm mới sau khi phục hồi |
| Chuyển thiết bị và ngày, cuộn qua hơn 500 mẫu | Không lẫn điểm giữa các máy, ngày hoặc lần ghép nối |
| Bấm dừng ở thông báo, thu hồi quyền hệ điều hành, hủy liên kết | Không gửi thêm mẫu mới, listener và dịch vụ dừng, quyền đọc bị thu hồi khi hủy liên kết |

## Tài liệu đối chiếu

- [Loại dịch vụ tiền cảnh và quyền của Android](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Quyền vị trí khi chạy](https://developer.android.com/develop/sensors-and-location/location/permissions/runtime)
- [Fused Location Provider](https://developers.google.com/android/reference/com/google/android/gms/location/FusedLocationProviderClient) và [LocationRequest.Builder](https://developers.google.com/android/reference/com/google/android/gms/location/LocationRequest.Builder)
- [MapLibre Native Android](https://maplibre.org/maplibre-native/android/examples/getting-started/), [OpenFreeMap](https://openfreemap.org/quick_start/), [quy tắc ghi công OSM](https://osmfoundation.org/wiki/Licence/Attribution_Guidelines) và [Geocoder](https://developer.android.com/reference/android/location/Geocoder)
- [Giao thức đồng bộ](../backend/README.md)
