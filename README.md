# HomeWatch · Follow

Một APK Android với hai vai trò. Phụ huynh đăng nhập bằng email và mật khẩu. Máy con xác nhận ghép nối bằng QR hoặc mã, tự bật GPS và đồng ý riêng cho từng phiên chia sẻ màn hình. Tên cài đặt **Follow** và package `vn.edu.course.follow` được giữ để tương thích với ứng dụng Firebase hiện có.

**Trạng thái ngày 27/12/2026** — Backend đã triển khai trên [VPS Oracle dùng Caddy](docs/WHOSECHEESE.md). [Kiểm tra sức khỏe API](https://api.whosecheese.click/health) trả HTTP 200 khi PostgreSQL và Redis sẵn sàng. Đặt `HOMEWATCH_API_URL=https://api.whosecheese.click` khi build Android. Cần [kiểm thử trên hai điện thoại](docs/TESTING.md) trước khi phát hành.

```text
Android Compose → ViewModel → Repository → OkHttp HTTPS/WSS
      │                                     │
      ├ Firebase Auth + App Check           ▼
      ├ FCM ← Firebase Admin ← Cloudflare → Nginx → NestJS /api/v1
      ├ Fused Location / MapLibre                     ├ PostgreSQL
      └ MediaProjection → WebRTC ←→ máy xem           └ Redis
                           └ Coturn nếu cần relay
```

[Backend](backend/README.md) dùng Node.js 24, TypeScript, NestJS và PostgreSQL 17. Redis giữ trạng thái tạm thời, nonce, hạn mức và chuyển sự kiện giữa các kết nối. Video đi qua WebRTC trực tiếp hoặc TURN. Android giữ MVVM, Hilt, Compose Material 3, Coroutines, StateFlow, Keystore, hai foreground service và bản đồ MapLibre. Xem [GPS](docs/GPS.md), [màn hình](docs/SCREEN.md), [STRIDE và MASVS](docs/SECURITY.md), [OpenAPI](backend/openapi.json).

**Chuyển đổi** — Bản mới không gọi Cloud Functions hoặc Firestore. Tài khoản Firebase Auth cũ vẫn đăng nhập được nếu giữ nguyên project. PostgreSQL khởi tạo trống. Chưa nhập lịch sử hay liên kết từ hệ thống cũ, cần ghép lại sau khi cả hai máy cập nhật. Trước khi chuyển người dùng thật, dừng chia sẻ, kiểm kê và sao lưu dữ liệu cũ, xác nhận phương án giữ hoặc xóa, chặn đọc ghi từ bản cũ rồi mới tắt tài nguyên không dùng. Việc sửa mã nguồn không thay đổi quyền hoặc xóa dữ liệu trên Firebase Console.

## 1. Chuẩn bị VPS Ubuntu LTS

Dùng Ubuntu Server 24.04 LTS, IPv4 công cộng tĩnh, đồng hồ đồng bộ và ổ đĩa mã hóa. Bắt đầu với khoảng 2 vCPU, 2–4 GB RAM. Máy nhỏ nên build image trên máy khác cùng kiến trúc. Theo dõi `docker stats`, dung lượng đĩa và băng thông thực tế.

1. Tạo tài khoản vận hành có sudo, cài public key vào `~/.ssh/authorized_keys` với thư mục 700 và tệp 600. Mở **phiên SSH thứ hai** để xác nhận đăng nhập bằng khóa trước khi tắt mật khẩu. Giữ console cứu hộ của nhà cung cấp.
2. Đặt `PubkeyAuthentication yes`, `PasswordAuthentication no`, `KbdInteractiveAuthentication no` và `PermitRootLogin no` trong `/etc/ssh/sshd_config.d/00-homewatch.conf`. Kiểm tra `sudo sshd -t` và `sudo sshd -T` rồi `sudo systemctl reload ssh`. Đối chiếu [OpenSSH của Ubuntu](https://documentation.ubuntu.com/server/how-to/security/openssh-server/).
3. Cài Docker Engine và Compose plugin từ [kho chính thức](https://docs.docker.com/engine/install/ubuntu/). Các lệnh quản trị sau chạy trong shell có quyền root trên VPS. Chỉ cấp quyền Docker cho người được phép đọc bí mật và quản trị máy.

```bash
apt-get update
apt-get install -y ca-certificates curl openssl python3 unzip ufw certbot python3-certbot-dns-cloudflare
install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
chmod a+r /etc/apt/keyrings/docker.asc
. /etc/os-release
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $VERSION_CODENAME stable" > /etc/apt/sources.list.d/docker.list
apt-get update
apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
systemctl enable --now docker
timedatectl set-ntp true
docker compose version
```

4. Đặt firewall **cả tại nhà cung cấp**. Chỉ cho IP quản trị vào SSH, chỉ [dải IP Cloudflare](https://www.cloudflare.com/ips/) vào TCP 443. Cho máy khách vào TCP/UDP 3478, TCP 5349 và UDP 49160–49259. Không mở 80, 3000, 5432, 6379 hoặc Docker API. IPv4 là đường TURN hiện được cấu hình. Không tạo AAAA cho TURN khi chưa có relay IPv6. [Docker có thể đi vòng UFW với cổng publish](https://docs.docker.com/engine/network/packet-filtering-firewalls/). Nginx còn kiểm tra dải IP nguồn. Ví dụ UFW dưới đây giả định SSH cổng 22. Đổi biến theo máy trước khi chạy.

```bash
read -rp 'IP quản trị SSH hoặc CIDR: ' ADMIN_NET
ufw default deny incoming
ufw default allow outgoing
ufw allow from "$ADMIN_NET" to any port 22 proto tcp
ufw allow 3478/udp
ufw allow 3478/tcp
ufw allow 5349/tcp
ufw allow 49160:49259/udp
# Thêm allowlist 443 ở mục 4 trước khi bật UFW.
```

## 2. Firebase và thông tin xác thực

1. Mở đúng dự án [Firebase Console](https://console.firebase.google.com/). Giữ gói Spark nếu các dịch vụ trong dự án phù hợp hạn mức. Trong Authentication → Sign-in method bật **Email/Password** và **Anonymous**. Không cần tạo Firestore, deploy hàm hay bật Blaze cho mã này.
2. Trong Project settings → General, chọn ứng dụng Android `vn.edu.course.follow`. Thêm SHA-1 và SHA-256 lấy từ `.\gradlew.bat :app:signingReport` cho từng khóa ký thực tế. Tải `google-services.json` vào `app/` **trên máy build**. Ghi lại Project ID và App ID Android dạng `1:…:android:…`. Không dùng mã số project thay App ID.
3. Vào App Check, đăng ký [Play Integrity](https://firebase.google.com/docs/app-check/android/play-integrity-provider) cho release theo kênh phân phối. Android Studio có thể [tự đăng ký bản debug](#debug-trong-android-studio). Không đăng mã lên Git hoặc gửi trong báo lỗi. Backend luôn kiểm tra ID token, trạng thái thu hồi, App Check và đúng App ID.
4. Bật Firebase Cloud Messaging API (HTTP v1). Trong Google Cloud Console cùng dự án → IAM & Admin → Service Accounts, tạo tài khoản riêng cho API. Tạo custom role cho `firebaseauth.users.get` để kiểm tra thu hồi và `cloudmessaging.messages.create` để gửi FCM. Gán role trên đúng dự án. Không cấp Owner, Editor hoặc quyền Firestore. Xem [xác minh phiên](https://firebase.google.com/docs/auth/admin/manage-sessions), [App Check backend riêng](https://firebase.google.com/docs/app-check/custom-resource-backend) và [gửi FCM](https://firebase.google.com/docs/cloud-messaging/send/admin-sdk).
5. Trong Keys của tài khoản dịch vụ, tạo khóa JSON nếu chính sách tổ chức cho phép. Chuyển qua SSH vào thư mục bảo mật trên VPS. Tệp phải là `service_account` có khóa RSA và `project_id` khớp. Chỉ API được mount đọc tệp ở `/run/firebase.json`. Giữ nó ngoài APK, image, Git và bản backup mã nguồn. Xoay khóa định kỳ, xác minh khóa mới trước khi vô hiệu hóa khóa cũ.
6. Trên máy build có thể chạy `.\gradlew.bat :app:processDebugGoogleServices :app:processReleaseGoogleServices` rồi `node scripts/check-firebase.mjs` để đối chiếu tài nguyên Android với cấu hình Auth. Lệnh thứ hai đọc cấu hình qua Internet, không kiểm tra đăng nhập, FCM hay quyền service account.

## 3. Bản đồ OpenStreetMap với MapLibre Native

Không cần tạo tài khoản bản đồ, đăng ký thẻ, API key hoặc bật Google Cloud Billing để tải bản đồ. Ứng dụng dùng [MapLibre Native Android 13.8.1](https://github.com/maplibre/maplibre-native/releases/tag/android-v13.8.1) qua AndroidView của Compose và tile vector từ [OpenFreeMap](https://openfreemap.org/). Google Play services vẫn phục vụ Fused Location Provider và trình quét QR.

1. Dùng nguyên cấu hình mặc định để chạy. Trong [MapGeometry.kt](app/src/main/java/vn/edu/course/follow/location/MapGeometry.kt), đối tượng `MapSource` chọn [Liberty](https://tiles.openfreemap.org/styles/liberty) cho giao diện sáng và [Dark](https://tiles.openfreemap.org/styles/dark) cho giao diện tối theo hệ thống.
2. Nếu tự vận hành nguồn tương thích OpenFreeMap, đặt `LIGHT` và `DARK` thành hai URL HTTPS trả về style JSON phiên bản 8. Kiểm tra các URL TileJSON, tile, glyph và sprite trong style. Cập nhật tên và liên kết ghi công trong `MapSource` và `Attribution()` theo giấy phép, rồi build lại. Không thay URL style bằng mẫu URL ảnh PNG.
3. Bản đồ hiển thị liên kết [OpenFreeMap](https://openfreemap.org/) · [© OpenMapTiles](https://openmaptiles.org/) · [© OpenStreetMap contributors](https://www.openstreetmap.org/copyright) ngay dưới khung nhìn. Không ẩn ghi công. Ứng dụng chỉ yêu cầu tài nguyên phục vụ khung nhìn, dùng bộ nhớ đệm của SDK, không tải hàng loạt hay tạo gói bản đồ ngoại tuyến.
4. Lớp nền có thể thiếu khi mất kết nối. Tọa độ, thời gian, sai số và danh sách điểm được xử lý độc lập. Nếu gặp lỗi, kiểm tra Internet, ngày giờ máy, DNS và hai URL style rồi bấm **Tải lại bản đồ**. Khi ứng dụng chưa có Firebase, không có thiết bị hay tọa độ để mở trang bản đồ. Có thể chạy kiểm thử MapLibre riêng theo [hướng dẫn GPS](docs/GPS.md).

## 4. Tên miền, TLS và cấu hình máy chủ

Xem [cấu hình cho api.whosecheese.click và cách kiểm tra lỗi 525](docs/WHOSECHEESE.md).

1. Chuyển nameserver tên miền sang Cloudflare, chờ zone hoạt động. Tạo bản ghi A `api` trỏ tới VPS, chọn **Proxied**. Tạo A `turn` cùng IPv4, chọn **DNS only**. TURN dùng giao thức và cổng riêng. Khi dùng chung IP, TURN làm lộ địa chỉ origin. Chặn truy cập trực tiếp vào API theo các bước trên.
2. Bật [Full (strict)](https://developers.cloudflare.com/ssl/origin-configuration/ssl-modes/full-strict/), Always Use HTTPS và [WebSockets](https://developers.cloudflare.com/network/websockets/). Tạo Cache Rule bỏ qua cache cho host API, tắt ghi log dữ liệu nhạy cảm. Không đặt JavaScript Challenge hoặc CAPTCHA lên endpoint ứng dụng. Đặt quy tắc chống lạm dụng cho handshake và REST phù hợp lưu lượng NAT di động. Không dùng proxy HTTP cho [bản ghi TURN](https://developers.cloudflare.com/dns/proxy-status/).
3. Trên máy phát triển, chạy `python scripts/package-vps.py` để tạo `build/HomeWatch-VPS.zip`. Chuyển ZIP qua SSH lên VPS rồi dùng sudo đặt tệp tại `/root/HomeWatch-VPS.zip`. Chạy các lệnh dưới đây **một lần** cho bản cài mới trong thư mục trống. Nếu đã có bản cài, xem [quy trình cập nhật](docs/BACKEND.md). Đặt `DOMAIN` là tên miền gốc, `PUBLIC_IPV4` là IP công cộng. Nếu VPS sau NAT 1:1, đặt `TURN_BIND_IPV4` là IP cục bộ và chuyển tiếp nguyên cổng. Điền cả hai biến Firebase. Không thêm dấu nháy hoặc đường dẫn vào tên miền.

```bash
# Cài mới trên VPS, giả sử ZIP ở /root. Giải nén trước khi đặt umask 077 cho bí mật.
install -d -m 750 /opt/homewatch
(umask 022 && unzip -n /root/HomeWatch-VPS.zip -d /opt/homewatch)
cd /opt/homewatch
umask 077
install -d -m 700 secrets secrets/nginx secrets/coturn backups
install -o 10001 -g 10001 -m 400 /root/firebase-admin.json secrets/firebase.json
test ! -e .env && cp .env.example .env
chmod 600 .env
for key in POSTGRES_PASSWORD MIGRATOR_PASSWORD API_DB_PASSWORD REDIS_PASSWORD TURN_SECRET; do
  sed -i "s/^$key=$/$key=$(openssl rand -hex 32)/" .env
done
nano .env
python3 deploy/cloudflare.py secrets/nginx
while read -r cidr flag; do ufw allow from "$cidr" to any port 443 proto tcp; done < secrets/nginx/cloudflare.conf
ufw show added
ufw enable
```

4. Tạo API token Cloudflare chỉ có Zone DNS Edit cho đúng zone. Ghi một dòng `dns_cloudflare_api_token = GIÁ_TRỊ` vào `/root/cloudflare.ini`, đặt quyền 600. Dùng [Certbot DNS-01](https://certbot-dns-cloudflare.readthedocs.io/en/stable/) để lấy hai chứng chỉ công khai riêng. TURN cần chứng chỉ mà Android tin cậy. Không dùng Cloudflare Origin CA cho TURN. Thay đường dẫn nếu đã đổi `SECRETS_DIR` và xuất biến này cho script.

```bash
chmod 600 /root/cloudflare.ini
DOMAIN=$(sed -n 's/^DOMAIN=//p' .env)
for host in api turn; do
  certbot certonly --dns-cloudflare --dns-cloudflare-credentials /root/cloudflare.ini \
    --dns-cloudflare-propagation-seconds 60 --cert-name "hw-$host" -d "$host.$DOMAIN"
done
sh deploy/install-cert.sh /etc/letsencrypt/live/hw-api nginx
sh deploy/install-cert.sh /etc/letsencrypt/live/hw-turn coturn
systemctl enable --now certbot.timer
install -m 750 deploy/renew-hook.sh /etc/letsencrypt/renewal-hooks/deploy/homewatch
certbot renew --dry-run
```

5. Thử hệ thống biệt lập trước. Dùng `config --quiet` để tránh in bí mật. Lần chạy đầu khởi tạo role SQL và migration. API chỉ khởi động sau khi migration thành công. Không đổi mật khẩu chỉ bằng cách sửa `.env` khi đã có volume PostgreSQL. Xem [vận hành, sao lưu và rollback](docs/BACKEND.md).

```bash
sh deploy/test.sh
docker compose config --quiet
docker compose build api
docker compose up -d --wait --wait-timeout 180
docker compose ps -a
docker compose exec -T nginx nginx -t
curl --fail "https://api.$DOMAIN/health"
```

Kết quả mong đợi là `{"ok":true}`, `migrate` thoát mã 0, năm dịch vụ còn lại healthy. Kiểm tra này chưa xác nhận IAM, FCM, App Check hoặc WebRTC qua Internet. Swagger UI chỉ mở trên mạng Docker tại `http://api:3000/docs/`. Dùng [tệp OpenAPI](backend/openapi.json) để xem ngoài VPS. Không đưa token thật vào dịch vụ xem tài liệu công cộng.

## 5. Build và thử Android

Dùng Android Studio tương thích AGP của [version catalog](gradle/libs.versions.toml), JBR đi kèm, Android SDK Platform 37, Build Tools và Platform Tools. Android tối thiểu API 26, cần Google Play services. Giữ dòng `sdk.dir` trong `local.properties`, thêm `HOMEWATCH_API_URL=https://api.ten-mien-cua-ban.vn` hoặc đặt biến môi trường cùng tên. Biến môi trường được ưu tiên. Chỉ nhập origin HTTPS. Ứng dụng tự nối `/api/v1/` và mở WSS. URL được đóng vào APK lúc build.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb devices
& $adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
```

Dùng cùng APK debug trên hai máy thử, thay `SERIAL` từng máy. Giữ bản debug trên MuMu để phát triển.

### Debug trong Android Studio

Chọn biến thể **debug**, kết nối máy thử qua USB hoặc mở máy ảo trong danh sách ADB rồi bấm **Run**. Gradle khởi chạy [công cụ đăng ký](scripts/register-debug.mjs) trên máy lập trình trong khoảng 90 giây. Công cụ chỉ xử lý tiến trình Follow mới mở ở màn hình trước, có cờ debug, có APK trùng mã băm với bản debug cục bộ và có mã App Check đúng ứng dụng. Công cụ chỉ đăng ký khi Firebase xác nhận mã bị từ chối. Mã và khóa quản trị không được ghi vào nhật ký hoặc nhúng vào APK.

Trên máy lập trình mới, cài Node.js 22 trở lên, chạy `npm --prefix backend ci`, đặt cấu hình Android và URL API như trên. Dùng tài khoản dịch vụ riêng có quyền đăng ký mã debug cho đúng dự án qua `GOOGLE_APPLICATION_CREDENTIALS` hoặc tệp cục bộ `secrets/firebase.json`. Không chia sẻ khóa máy chủ cho người nhận APK. Chỉ kết nối thiết bị thử tin cậy. Đặt `HOMEWATCH_DEBUG_REGISTRATION=false` trong `local.properties` để tắt đăng ký và ngăn đăng ký lại khi thu hồi mã.

Xem trạng thái trong `build/debug-registration.log`. Nếu lần đăng nhập đầu xảy ra trước khi Firebase xác nhận, hãy mở lại Follow. Khi cài bằng ADB thủ công, mở Follow rồi chạy `node scripts/register-debug.mjs` từ thư mục gốc để kiểm tra tất cả bản debug đang mở trên các máy kết nối. Nếu không có quyền quản trị, dùng [quy trình đăng ký thủ công của Firebase](https://firebase.google.com/docs/app-check/android/debug-provider).

### APK gửi trực tiếp cho điện thoại Android

Chỉ gửi `build/Follow.apk` đã ký. Người nhận không cần mã debug, tài khoản Firebase Console hay máy tính. Họ vẫn cần cho phép cài đặt từ nguồn đã chọn, đăng nhập hoặc ghép nối, rồi cấp quyền cho tính năng muốn dùng. Máy đã cài bản debug cùng package không thể cập nhật trực tiếp sang bản release do khác chữ ký. Gỡ bản debug sẽ xóa dữ liệu cục bộ, vì vậy hãy xử lý liên kết cũ trước khi chuyển.

Trên máy build Windows, giữ khóa ký trong `%USERPROFILE%\.android\homewatch-signing`. Sao lưu khóa và mật khẩu an toàn, tách biệt với APK. Dùng lại khóa này cho các bản cập nhật và tăng `versionCode` mỗi lần phát hành.

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat --no-daemon --no-configuration-cache "-Porg.gradle.java.installations.auto-detect=false" "-Porg.gradle.java.installations.paths=$env:JAVA_HOME" :app:testDebugUnitTest :app:assembleRelease :app:lintRelease
if ($LASTEXITCODE -eq 0) { .\scripts\sign-release.ps1 }
```

Kiểm tra [Play Integrity API](https://console.cloud.google.com/apis/library/playintegrity.googleapis.com?project=homewatch-fc004) đã bật cho đúng dự án. Firebase cần SHA-256 của khóa phát hành. Với [phân phối ngoài Google Play](https://firebase.google.com/docs/app-check/android/play-integrity-provider), App Check yêu cầu `MEETS_DEVICE_INTEGRITY`, không bắt buộc `PLAY_RECOGNIZED` hoặc `LICENSED`. Máy ảo, máy root hoặc thiết bị thiếu Google Play có thể bị từ chối. Chạy thử các bước sau trên hai điện thoại thật trước khi gửi rộng rãi.

1. Máy phụ huynh dùng Wi-Fi, đăng nhập và tạo mã. Máy con dùng dữ liệu di động, xác nhận tên và ghép mã trong 5 phút. Nhập lại mã phải bị từ chối.
2. Chỉ bật GPS sau khi đồng ý quyền và thông báo. Kiểm tra marker, độ chính xác, lịch sử, mất mạng, điểm cuối và dừng từ thông báo. Xem [kịch bản GPS](docs/GPS.md).
3. Xin xem màn hình, thử từ chối, sau đó thử phiên mới và đồng ý trong hộp thoại Android. Kiểm tra FCM ở nền, đổi chiều, chất lượng, kết nối trực tiếp và relay. Dừng từ từng bên. Xem [kịch bản video](docs/SCREEN.md).
4. Hủy liên kết khi đang chia sẻ. Xác nhận máy phụ huynh mất quyền, phiên cũ không mở lại được và ghép nối mới không hiện lịch sử trước đó.

## 6. Chi phí

Theo [bảng giá Firebase](https://firebase.google.com/pricing), FCM không tính phí, Auth email/mật khẩu, Anonymous và App Check chịu giới hạn dịch vụ hoặc nhà cung cấp. Kiểm tra quota trong Console trước khi mở rộng. MapLibre và OpenFreeMap không cần khóa tính phí. Cloudflare DNS/proxy có gói miễn phí, một số tính năng WAF và lưu log nâng cao có thể cần trả phí. VPS, tên miền, sao lưu và băng thông TURN là chi phí riêng. Ở 2,5 Mbit/s, một giờ video qua relay tương đương khoảng 1,125 GB đi ra và từng đó đi vào, chưa tính overhead. Kiểm tra cách VPS tính lưu lượng.

[Giấy phép Be Vietnam Pro](docs/BeVietnamPro-OFL.txt) · [Kế hoạch và phạm vi](docs/PLAN.md)
