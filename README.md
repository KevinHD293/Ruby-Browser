# Yue Browser (`vn.tp.yue`) — by Tịch Phong

> Trình duyệt Android siêu nhẹ (**~5.8 MB** `arm64-v8a`), tốc độ cao, tải xuống đa luồng trong nền, phát video chạy nền & PiP mượt mà, tùy biến tinh gọn đa phong cách, kết hợp mỹ cảm cổ phong **Nguyệt (Trăng) × Hệ sinh thái Tịch Phong**.

[![GitHub Releases](https://img.shields.io/github/v/release/doccosau/Yue-Browser?display_name=tag&style=flat-square)](https://github.com/doccosau/Yue-Browser/releases)
[![Android MinSDK](https://img.shields.io/badge/Android-7.0%2B%20(API%2024--35)-0F766E?style=flat-square)](https://github.com/doccosau/Yue-Browser)
[![Core](https://img.shields.io/badge/Core-Kotlin%20%2B%20Rust%20(16%20KB%20ELF)-1E293B?style=flat-square)](rust/yue-core)
[![Zero Telemetry](https://img.shields.io/badge/Telemetry-Zero%20Firebase%20%2F%20GMS-047857?style=flat-square)](android/app/src/main/AndroidManifest.xml)

---

## Tính năng nổi bật

- **Siêu nhẹ & không phình to:** Dung lượng `arm64-v8a` chỉ **~5.8 MB** (giới hạn kiến trúc `<= 6.00 MB`), toàn bộ biểu tượng và minh họa vẽ bằng **SVG thuần** (0 emoji, 0 Compose/Material/Firebase/Play Services), hỗ trợ căn lề trang **16 KB ELF** chuẩn Android 15+.
- **Giao diện Yue UI, Đồng bộ màu trang web & Trình chuyển Tab đa chế độ:**
  - 6 bố cục (*Yue UI Thanh nổi*, *Thanh đáy gọn*, *Thanh trên chuẩn*, *Hai tầng đối xứng*, *Cụm kép dưới đáy*, *Thanh tab ngang*), 3 chế độ menu công cụ cân đối 20 nút, 6 bảng màu (*Theo hệ thống, Sáng, Tối, AMOLED, Nguyệt Bạch, Mặc Lam*) và 5 màu nhấn cổ phong (*Thiên Thanh, Thanh Lam, Chu Sa, Phỉ Thúy, Tử Đằng*).
  - **Đồng bộ màu giao diện theo từng tab trang web** (tự thích ứng thanh trạng thái, điều hướng và thanh công cụ theo `theme-color` / nền đầu trang).
  - **Trình chuyển Tab 4 chế độ** (*Lưới 2 cột, Thẻ xếp dọc, Thẻ xếp ngang* có thu phóng phối cảnh & vuốt lên đóng tab, *Danh sách thu gọn*) cùng **hộp thoại SVG thống nhất** thay thế hoàn toàn popup hệ thống cũ.
- **Khiên chặn quảng cáo chuẩn Brave (`adblock-rust` + `ArcSwap`):**
  - Đóng gói sẵn FlatBuffers `shields.dat` (> 21.000 luật từ Brave, uBlock Origin `filters`/`quick-fixes`/`unbreak`, ABPVN, Peter Lowe, AdGuard Mobile) khởi động < 15 ms.
  - Tích hợp sẵn thư viện scriptlet uBlock Origin (`set-constant`, `json-prune`, `trusted-rpfr`, `trusted-replace-xhr-response`, `trusted-click-element`, `aopr`, `aeld`, `nostif`, `nowoif`, v.v.) và bộ lọc phần tử nâng cao (`:has-text`, `:upward`, `:matches-css`, `:remove()`).
  - Tách riêng bộ máy cho quy tắc thủ công của người dùng & *Chọn chặn phần tử trực quan*; tự động cập nhật bộ lọc nền mỗi 12 giờ.
- **Phát Video Chạy Nền, Hình trong hình (PiP) & Media Control hoàn chỉnh:**
  - Chặn quảng cáo YouTube chuyên sâu (`yt_ad_shield.js` lọc `adPlacements`/`adSlots` tại gốc và tua/ẩn quảng cáo), giữ luồng âm thanh & GPU surface ổn định không đen màn hình.
  - Hỗ trợ **PiP** cả toàn màn hình lẫn video nhúng với nút **Nghe nhạc nền (Headphones)** ngay trong cửa sổ nổi PiP.
  - Hiển thị **ảnh bìa (Artwork)** trên màn hình khóa & thanh thông báo, giữ đúng địa chỉ nguồn trang (ví dụ **`nhacquan.io.vn`** dù phát qua nguồn YouTube nhúng), và chạm thông báo quay lại đúng tab đang phát mà không tải lại trang.
- **DNS Bảo mật (DoH/DoT Dual-Stack IPv4 + IPv6):** Split-tunnel VPN nội bộ viết bằng Rust (`rustls`) hỗ trợ Cloudflare, Google, AdGuard DNS, Quad9, OpenDNS, CleanBrowsing hoặc máy chủ DoH tùy chỉnh; tự phản hồi `TCP RST|ACK` cổng DoT (853) tránh lỗi *DNS riêng tư không có kết nối mạng*, phát hiện xung đột Private DNS máy và ngắt/bật kết nối tức thì ngay trên công tắc ứng dụng.
- **Trình tải xuống đa luồng trong nền & Bắt media:** Tải đa luồng tăng tốc (1 / 4 / 8 luồng), chạy nền kèm thông báo tiến trình, hỗ trợ tạm dừng/tiếp tục/lọc tệp; bắt video/HLS/DASH, âm thanh, ảnh theo từng tab và giải mã HLS AES-128 sang `.mp4` ngay trong thư viện Rust.
- **Công cụ thiết thực cho người dùng Việt & Quốc tế:**
  - **Dịch trang tức thì** ngay trên giao diện trang (chuyển đổi 1 chạm giữa Bản dịch và Bản gốc cho 10 ngôn ngữ).
  - **Quét mã QR siêu nhẹ** (`Camera2` + Rust `rqrr`, hỗ trợ đèn pin, quét ảnh từ thư viện, ảnh cắt sát viền và mã QR nền tối).
  - **Chế độ máy tính (Desktop)** giả lập `navigator.userAgentData` + viewport `1120px`, đổi User Agent toàn cục/theo từng trang, xem mã nguồn trang, mở liên kết bằng ứng dụng đã cài trên máy (hỗ trợ YouTube / Morphe / ReVanced, **Tịch Phong Nhạc Quán**, Zalo, Shopee, MoMo).
  - **Hệ sinh thái Tịch Phong & Ủng hộ dự án (VietQR):** Trung tâm ứng dụng Tịch Phong (*Power Intelligence, Nhạc Quán, Honor Toolkit, 24 Tiết Khí, Tịch Phong Share, Theme Extractor*), tự kiểm tra phiên bản mới, kèm tạo mã VietQR & 1 chạm mở 15+ ứng dụng ngân hàng Việt Nam; **Trang Giới thiệu (About)** chuyên sâu trong Cài đặt.
  - **Quản lý Dấu trang & Lịch sử toàn màn hình**, **Tab Ẩn danh cô lập tiến trình riêng (`:incognito`)** với `FLAG_SECURE`, và **Song ngữ Việt / Anh**.
  - **Chế độ Đọc sách (Reader Mode)** trích xuất bài viết sạch sẽ với 3 nền (*Giấy sáng, Vàng dịu, Ban đêm*) và phóng to/thu nhỏ chữ tức thì.
  - **Xuất & Chia sẻ toàn diện:** Sao chép liên kết sạch 1 chạm (tại thanh địa chỉ, Site Info, Menu nhanh), **tạo & chia sẻ Mã QR ngoại tuyến**, in/lưu **PDF**, lưu trang **ngoại tuyến (.mht)**, chụp ảnh màn hình / **chụp cuộn toàn trang**, thu phóng cỡ chữ `50%–200%`.
  - **Tiện ích mở rộng & Kho tiện ích di động (`.user.js`):** Duyệt và cài đặt trực tiếp các tiện ích tối ưu cho di động qua Kho tiện ích tích hợp, xem trang Chi tiết kèm nút dịch theo yêu cầu, quản lý quyền/tệp phụ trợ (`@require`/`@resource`/`GM_*`) và thực thi `document-start` vượt CSP với nhân khớp URL trong Rust.
  - **Quyền từng trang web & Sửa Cookie:** Chặn kịch bản, chặn cửa sổ bật lên, ghi nhớ chế độ máy tính, quyền vị trí và xem/sửa/xóa Cookie trực tiếp, kèm **Bảng kiểm tra trang (Web Inspector)** và **Cử chỉ vuốt video toàn màn hình** (độ sáng, âm lượng, tua).
  - **Kho mật khẩu mã hóa phần cứng (`AndroidKeyStore AES-256-GCM`) & Sao lưu toàn bộ:** Bảo vệ bằng khóa màn hình trước khi xem/sao chép; xuất/khôi phục toàn bộ cài đặt, dấu trang và xuất/nhập dấu trang chuẩn `.html` tương thích Chrome/Firefox/Via.

---

## Cơ chế Cập nhật OTA qua GitHub Releases

Yue tích hợp sẵn trình cập nhật OTA ([`YueOtaUpdater.kt`](android/app/src/main/java/vn/tp/yue/ota/YueOtaUpdater.kt)) kiểm tra trực tiếp từ **GitHub Releases** (`doccosau/Yue-Browser`):

1. **Tự động & Thủ công:** Kiểm tra phiên bản mới định kỳ mỗi 24 giờ khi mở app (có thể tắt trong Cài đặt) hoặc bấm **Cài đặt → Giới thiệu về Yue → Kiểm tra cập nhật**.
2. **Chọn đúng kiến trúc CPU:** Tự chọn tệp APK khớp `Build.SUPPORTED_ABIS` (`arm64-v8a`) từ mục `assets` của bản phát hành mới nhất.
3. **Kiểm định an toàn 3 lớp trước khi cài đặt:**
   - Chỉ tải qua `HTTPS` từ tên miền hợp lệ của GitHub.
   - Kiểm tra **SHA-256** (khớp với `digest` từ GitHub API hoặc tệp `SHA256SUMS.txt` đi kèm release).
   - So khớp **Package ID (`vn.tp.yue`)**, chặn hạ cấp (`versionCode`), và đối chiếu **chứng chỉ ký APK (Signing Certificate SHA-256)** khớp với bản đang cài trên máy trước khi gọi bộ cài Android.

---

## Kiến trúc mã nguồn

```text
yue-browser/
├── VERSION                          # Phiên bản đồng bộ toàn dự án (ví dụ: 1.0.1 -> 10001)
├── .github/workflows/android.yml    # CI build Rust + Gradle + 10-Gate + tự phát hành Release khi push tag v*
├── scripts/
│   ├── generate_launcher_icons.py   # Sinh bộ icon Nguyệt Quỹ cho 5 mật độ + Adaptive Monochrome
│   ├── build_rust_core.py           # Biên dịch libyue_core.so (cargo-ndk, căn lề 16 KB ELF)
│   └── verify_yue_apk.py            # Bộ kiểm định chất lượng 10 cổng bắt buộc
├── rust/yue-core/src/               # Thư viện lõi bản địa (JNI -> libyue_core.so)
│   ├── adblock_engine.rs            # adblock-rust + ArcSwap + FlatBuffers snapshot + PermissionMask
│   ├── scriptlets.rs                # Thư viện scriptlet uBO + redirect surrogates
│   ├── dns_vpn/                     # Tun DNS parser IPv4/IPv6 + DoH/DoT connection pool (rustls)
│   ├── hls/                         # Trình phân tích & tải HLS + giải mã AES-128
│   ├── media_sniffer.rs             # Phân loại đa phương tiện thông minh
│   ├── qr_scanner.rs                # Bộ giải mã QR 3 lượt trên rqrr
│   ├── userscripts.rs               # Phân tích header & so khớp URL chuẩn Userscript
│   └── url_engine.rs                # Chuẩn hóa URL WHATWG, dọn tham số theo dõi, kiểm tra SSRF
└── android/app/src/main/java/vn/tp/yue/
    ├── core/                        # YueBrowserActivity, YuePageExporter, TabManager, ExternalAppLauncher
    ├── data/                        # YueDbHelper (v6), YueDataProvider, YueBackupManager, YuePasswordVault
    ├── dns/                         # YueDnsVpnService, YueSecureDnsActivity
    ├── downloads/                   # DownloadCoordinator, YueDownloadsActivity, YueDownloadsFileProvider
    ├── ecosystem/                   # YueEcosystemPage, EcosystemOtaChecker, YueDonatePage, VietQrGenerator
    ├── media/                       # BackgroundMediaController, YueVideoGestureOverlay, PipController, YueCinemaActivity
    ├── ota/                         # YueOtaUpdater (GitHub Releases OTA)
    ├── qr/                          # YueQrScannerActivity, QrMatrixEncoder
    ├── shields/                     # ShieldsManager, YueShieldsActivity, ElementBlocker
    ├── userscripts/                 # YueUserscriptEngine, YueUserscriptsActivity, YueExtensionsStoreActivity, YueExtensionDetailActivity, UserscriptAssetStore
    └── ui/                          # YueTheme, YueDialogs, YueTabSwitcherView, YueAboutPage, YueReaderActivity, YueSettingsActivity
```

---

## Hướng dẫn Build từ mã nguồn

### Yêu cầu môi trường
- **JDK 17** (`JAVA_HOME`)
- **Android SDK** (`compileSdk 35`, `NDK 27.0.12077973`)
- **Rust toolchain** (`rustup target add aarch64-linux-android`) + `cargo-ndk`
- **Python 3**

### Các bước build & kiểm định

```bash
# 1. Sinh biểu tượng ứng dụng
python3 -B scripts/generate_launcher_icons.py

# 2. Chạy unit test & biên dịch nhân Rust (căn lề 16 KB)
cd rust/yue-core && cargo test --lib && cd ../..
python3 -B scripts/build_rust_core.py --abis arm64-v8a

# 3. Đóng gói Release APK (R8 full minify + resource shrink)
cd android
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew assembleRelease --no-daemon

# 4. Chạy bộ kiểm định 10 cổng chất lượng
cd ..
python3 -B scripts/verify_yue_apk.py
```

### Phát hành phiên bản mới (Build trực tiếp trên máy & Upload GitHub Release)

1. Cập nhật số phiên bản trong tệp `VERSION` (ví dụ `1.0.2`) rồi build + kiểm định + đóng gói thư mục `dist/`:
   ```bash
   cd android && JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 ./gradlew assembleRelease --no-daemon
   cd .. && python3 -B scripts/verify_yue_apk.py
   VER=$(cat VERSION | tr -d '[:space:]')
   mkdir -p dist
   cp android/app/build/outputs/apk/release/app-arm64-v8a-release.apk "dist/Yue-${VER}-arm64-v8a.apk"
   (cd dist && sha256sum "Yue-${VER}-arm64-v8a.apk" > SHA256SUMS.txt)
   ```
2. Commit thay đổi và đẩy tag `v1.0.2` lên GitHub:
   ```bash
   git add -A
   git commit -m "Release v1.0.2"
   git tag -a v1.0.2 -m "Release v1.0.2"
   git push origin main --tags
   ```
3. Mở trang **Releases** trên GitHub cho tag vừa tạo và đính kèm 2 tệp `dist/Yue-<VER>-arm64-v8a.apk` và `dist/SHA256SUMS.txt` để người dùng Yue nhận OTA trực tiếp trong ứng dụng.

> **Lưu ý về chữ ký APK cho OTA:** Bản phát hành đọc keystore release cố định từ `android/local.properties` (`yue.storeFile`, `yue.storePassword`, `yue.keyAlias`, `yue.keyPassword`) hoặc biến môi trường (`YUE_KEYSTORE_PATH`, `YUE_KEYSTORE_PASSWORD`, `YUE_KEY_ALIAS`, `YUE_KEY_PASSWORD`) — tuyệt đối không commit tệp `.jks` lên repo — giúp mọi bản cập nhật OTA giữ nguyên một chứng chỉ ký duy nhất.

---

## Nhật ký thay đổi — `v1.0.8`

Xem video toàn màn hình thật sự, trình tải xuống mạnh hơn hẳn, dấu trang có thư mục và đọc offline, DNS bảo mật và chặn quảng cáo được nâng cấp.

- **Toàn màn hình thật sự:**
  - Video ngang tự xoay ngang, video dọc giữ dọc, kể cả khi đang khóa xoay màn hình. Thoát ra là trở lại hướng cũ.
  - Video phủ kín cả vùng tai thỏ / camera đục lỗ và thanh trạng thái (Android 9 đến 14), không còn dải trắng hay viền thừa.
  - Có thể tắt tự xoay trong **Cài đặt → Cử chỉ → Tự xoay khi xem video toàn màn hình**. Máy tính bảng và chế độ chia đôi màn hình không bị ép xoay.
- **Bộ điều khiển trên video** (chạm vào video để hiện, tự ẩn sau 3 giây):
  - **Tốc độ** 0.5x đến 2x, **Xoay màn hình**, **Hình trong hình (PiP)**, **Tải video** (khi trang có video tải được).
  - **Khóa màn hình** để không chạm nhầm khi xem.
  - **Nhấn giữ** để xem nhanh 2x, thả tay trở về tốc độ cũ.
  - **Chụm hai ngón** để phóng video lấp đầy màn hình, chụm vào để trở về vừa khung.
  - Vẫn giữ vuốt chỉnh độ sáng, âm lượng và tua như trước.
- **Tải xuống mạnh và bền hơn:**
  - Mất mạng giữa chừng thì tải xuống chuyển sang **Đang chờ mạng** và tự tải tiếp khi có mạng lại, kể cả khi đã thoát Yue. Bật **Chỉ tải qua Wi‑Fi** thì chuyển sang dữ liệu di động sẽ tạm dừng và chờ Wi‑Fi.
  - Link hết hạn (video mạng xã hội): bấm **Lấy link mới**, Yue mở lại trang, tìm đúng file và tải tiếp từ chỗ dở.
  - Android 11 trở lên ghi thẳng vào thư mục Tải xuống, không cần chép lại khi xong: file lớn xong nhanh hơn và không tốn gấp đôi bộ nhớ.
  - Tự chia nhỏ phần tải chậm cho các luồng đã xong việc, file lớn nhanh hơn rõ.
  - Video HLS (m3u8) **tạm dừng và tải tiếp** được, không phải tải lại từ đầu; thêm nút Tạm dừng trên thông báo.
  - Video tách hình và tiếng (DASH, ví dụ Bilibili) được tải và **ghép thành một file MP4**.
  - Âm thanh trong video HLS ghép sang MP4 được sửa đúng nhịp, không còn lệch hay rè.
  - Cài đặt mới: **Số file tải cùng lúc** (1 đến 5) và **Giới hạn tốc độ khi dùng dữ liệu di động**.
  - Bấm **Thử lại** sẽ tải tiếp từ chỗ đang dở; kiểm tra đủ bộ nhớ trống trước khi tải.
- **Bắt video trên trang (Media):**
  - Mỗi video có **ảnh bìa**, thời lượng, độ phân giải và dung lượng; các bản chất lượng khác nhau của cùng video được gộp lại, bấm tải để chọn chất lượng.
  - Tên file lấy theo tiêu đề trang thay cho tên link khó đọc.
  - Danh sách tải xuống và thông báo hiện ảnh thu nhỏ của video, ảnh (cửa sổ ẩn danh không lưu ảnh thu nhỏ).
  - Áp dụng quy tắc bắt media theo từng trang từ Yue Hub (kèm bộ mặc định sẵn trong máy), tự loại bỏ clip quảng cáo khỏi danh sách và gửi đúng `Referer` khi tải.
- **Dấu trang:**
  - **Thư mục**: tạo, đổi tên, xóa (dấu trang bên trong được giữ lại), chuyển dấu trang giữa các thư mục.
  - **Yêu thích**: hiện thành thanh ngay trên trang tab mới.
  - **Đọc sau**: nhấn giữ nút Đọc trong menu để lưu bài, đọc được cả khi không có mạng.
  - **Kéo để sắp xếp** thứ tự, có biểu tượng trang web cho từng dấu trang và phím tắt.
  - Nhấn giữ nút Dấu trang trong menu để chọn thư mục, thêm vào Yêu thích hoặc Đọc sau.
  - Nhập và xuất file HTML **giữ nguyên thư mục**; thanh dấu trang của Chrome, Firefox, Edge thành mục Yêu thích.
- **DNS bảo mật:**
  - Máy chủ tùy chỉnh nhận cả `tls://` (DNS-over-TLS) bên cạnh `https://`, dùng được NextDNS, ControlD.
  - **Máy chủ dự phòng**: máy chủ đã chọn không trả lời thì tra bằng Cloudflare (hoặc Quad9), có thể tắt để giữ bộ lọc gia đình chặt.
  - **Đo tốc độ** tất cả máy chủ cùng lúc, hiện số ms trên từng dòng.
  - **Nhật ký truy vấn** (tùy chọn): xem 300 lượt tra cứu gần nhất, tên nào bị chặn. Chỉ giữ trong bộ nhớ, không ghi ra máy.
- **Chặn quảng cáo (Shields):**
  - Thêm bộ lọc **AdGuard Base + EasyList** (bật sẵn) và các bộ tùy chọn: URL Tracking, Annoyances, Social Media, Cookie Notices.
  - **Bóc tracker ẩn** (CNAME): khi bật DNS bảo mật, tracker giấu sau địa chỉ của chính trang web cũng bị chặn.
  - **Thống kê**: số mục chặn mỗi ngày trong 7 ngày, tên miền bị chặn nhiều nhất, trang bị chặn nhiều nhất.
  - Chạm biểu tượng ổ khóa trên thanh địa chỉ để xem **số mục đã chặn trên trang**, bật tắt chặn cho trang và **ẩn một phần tử**.
  - Bật một bộ lọc mới là được tải về ngay; bộ lọc lớn không còn bị cắt ngắn khi tải.
  - Thêm danh sách **Yue Hotfix** cập nhật nhanh từ Yue Hub; các bộ lọc tải lỗi sẽ tự thử lại tối đa mỗi 6 giờ thay vì mỗi lần mở ứng dụng.
- **Thông báo nhanh kiểu Yue** trên toàn ứng dụng: thẻ bo tròn theo màu giao diện, có biểu tượng thành công, lỗi, tải xuống.
  - Tải xuống báo **Đang tải**, **Đã tải xong** kèm nút **Mở**, hoặc **Tải không thành công** kèm nút **Xem**.
- **Tối ưu dung lượng:** Biểu tượng ứng dụng (API 24–25) dùng WebP không mất dữ liệu, giữ nguyên độ nét và giảm dung lượng APK (~6.04 MB).
- **Sửa lỗi:**
  - Xoay máy khi đang xem toàn màn hình làm trang tải lại sang chế độ máy tính và thoát video.
  - Lướt web trên điện thoại mà xoay ngang thì trang tự tải lại sang bản máy tính. Giờ chỉ máy tính bảng và máy gập khi mở ra mới tự dùng bản máy tính.
  - Tải video lớn (trên 200 MB, ví dụ từ Xiaohongshu) bị báo lỗi giữa chừng.
  - Độ sáng chỉnh trong lúc xem video không trở lại bình thường sau khi thoát toàn màn hình.
  - Tải video HLS bị đóng ứng dụng ở bản phát hành.
  - Tải xuống bị kẹt ở trạng thái "đang tải" sau khi ứng dụng bị đóng đột ngột.

---

## Nhật ký thay đổi — `v1.0.7`

Giọng đọc Microsoft miễn phí cho Yue Voice, Yue EQ hiểu thiết bị âm thanh đang dùng, và hiệu ứng chuyển động mượt trên toàn ứng dụng.

- **Yue Voice 1.4.0 — Giọng Microsoft Edge miễn phí, không cần key:**
  - Bộ đọc Edge chạy ngay trong Yue (lõi Rust), hơn 300 giọng Neural: Hoài My, Nam Minh, Xiaoxiao, Jenny…
  - Chế độ **Tự động** chọn giọng theo ngôn ngữ của từng đoạn (Việt, Trung, Anh, Nhật, Hàn).
  - Tìm giọng, lọc theo ngôn ngữ, giọng yêu thích và nghe thử ngay trong cài đặt.
  - **Tô sáng từng từ** đúng lúc giọng đọc phát âm.
  - Đoạn kế tiếp được chuẩn bị sẵn trong lúc đang đọc nên chuyển đoạn liền mạch; tạm dừng rồi đọc tiếp không phải tải lại.
  - Khi mạng lỗi, Yue Voice dừng lại và hiện nút **Thử lại** hoặc **Đọc bằng giọng máy**; có thể bật tự đọc tạm bằng giọng máy.
  - Bỏ giọng Azure (không còn phải nhập key); key Azure cũ đã lưu được xóa.
  - Lưu ý: đây là dịch vụ trực tuyến không chính thức của Microsoft, giọng tiếng Việt đôi lúc chậm hoặc lỗi.
- **Yue EQ 1.2.1 — Hiểu thiết bị âm thanh đang dùng:**
  - Tự nhận loa ngoài, loa Bluetooth, tai nghe Bluetooth, tai nghe dây, DAC USB, HDMI và ô tô; tai nghe, DAC và ô tô giữ âm thanh nguyên bản, chỉ loa ngoài mới được tinh chỉnh. Có thể đánh dấu một thiết bị Bluetooth là loa.
  - **Âm lượng thông minh** theo chuẩn LUFS, bù trầm bổng khi nghe nhỏ.
  - Preset **Tự động** chọn kiểu nhạc, video hoặc giọng nói theo trang.
  - Bộ giới hạn true-peak, tăng độ lớn (+2,5 đến +10 dB) và 14 kiểu âm thanh vòm 3D kèm 7 kiểu phòng vang.
- **Chuyển động mượt trên toàn ứng dụng:**
  - **Vuốt lùi xem trước** (Android 13 trở lên): trang trượt theo ngón tay, kể cả trong các trang cài đặt.
  - Bảng và hộp thoại mở, đóng có hiệu ứng, kéo xuống để đóng; danh sách tab, thanh địa chỉ, thanh tìm kiếm và dịch trang đều có chuyển động.
- **Sửa lỗi:**
  - Thoát video toàn màn hình bị nhảy lên đầu trang (cả tab thường và tab ẩn danh).
  - Yue EQ có lúc không nhận ra tai nghe Bluetooth và coi là loa ngoài.

---

## Nhật ký thay đổi — `v1.0.6`

Hoàn thiện khung tiện ích mở rộng, ra mắt 2 tiện ích chính chủ của Yue, sắp xếp lại toàn bộ cài đặt và đưa Yue lên đảo động trên thanh trạng thái.

- **Ra mắt Yue Voice — Đọc truyện và báo:** Đọc to truyện chữ và bài báo bằng giọng có sẵn trên máy, hoặc giọng Microsoft Hoài My, Nam Minh khi nhập key Azure Speech của riêng bạn (gói F0 miễn phí 500.000 ký tự mỗi tháng). Tự sang chương mới, hẹn giờ tắt, tô sáng đoạn đang đọc, và tự chuyển về giọng của máy khi giọng Microsoft gặp lỗi.
- **Ra mắt Yue EQ — Âm thanh loa ngoài Honor:** 5 preset 10 băng tần cho loa ngoài (*Trầm Lực, Thanh Ca, Linh Tiêu, Hòa Tấu, Đàm Thoại*) cùng chế độ Tùy chỉnh, Psycho Bass làm dày tiếng trầm cho loa nhỏ, bộ giới hạn chống vỡ tiếng và tùy chọn tắt EQ riêng cho từng trang.
- **Hoàn thiện khung tiện ích mở rộng:**
  - Thanh **Tiện ích đang bật** ngay trong menu, kèm bảng riêng cho từng tiện ích: chạy lệnh trên trang hiện tại, xem cấu hình đã lưu và khôi phục mặc định.
  - Hiển thị icon riêng của tiện ích (`@icon`) và huy hiệu xác thực **Tiện ích chính chủ Yue**.
  - Trang **Chi tiết tiện ích** hiển thị mô tả tính năng riêng của từng tiện ích.
  - Tiện ích tự theo bảng màu, màu nhấn và chế độ sáng, tối đang dùng của Yue.
  - API giọng đọc `GM_tts` cho tiện ích, hỗ trợ đổi bộ đọc và mở nhanh cài đặt giọng nói Android.
- **Bảo mật:**
  - Vá lỗ hổng ở XHR cùng nguồn khiến một trang web có thể mượn cookie đăng nhập để đọc dữ liệu của trang khác.
  - Cách ly API tiện ích: trang web không còn đọc được dữ liệu tiện ích đã lưu (ví dụ key Azure) hay giả danh tiện ích; tiện ích chỉ gọi được các API `GM_*` đã khai báo trong `@grant`.
  - Không ghi nội dung đang đọc vào nhật ký hệ thống.
- **Đảo động trên thanh trạng thái:**
  - **Yue Voice lên đảo của mọi hãng:** khi đang đọc truyện, tên chương và tiến độ (đoạn x trên y) hiện ở viên nhạc của Honor Magic Capsule, Xiaomi HyperIsland, Samsung Now Bar, OPPO / OnePlus Fluid Cloud, vivo Origin Island và màn hình khóa. Điều khiển ngay trên đảo: phát, tạm dừng, đoạn trước, đoạn sau, kéo thanh tiến độ để nhảy đoạn.
  - **Đọc tiếp khi khóa màn hình:** Yue Voice không còn ngừng đọc khi tắt màn hình hoặc chuyển sang ứng dụng khác.
  - **Tiến độ tải xuống lên đảo** trên Android 16 trở lên (Live Updates): phần trăm hiện ngay trên thanh trạng thái.
  - Mục **Media › Đảo động trên thanh trạng thái**: bật/tắt và xem nhanh quyền Live Updates của hệ thống.
- **Trang cài đặt Thao tác mới**, gom mọi cử chỉ về một chỗ:
  - Cuộn trang: **Cuộn quán tính mượt** (mới), tự ẩn thanh công cụ, kéo để tải lại.
  - Vuốt: vuốt cạnh để lùi/tiến, cử chỉ trên video toàn màn hình.
  - Nhấn giữ: nút Home, nút Menu.
  - Phím cứng: **Phím âm lượng để lật trang** (mới), tự trả về chỉnh âm lượng khi đang phát âm thanh.
- **Tùy chọn mới:**
  - **Trang chủ cho nút Home:** chọn Trang tab mới của Yue hoặc một địa chỉ riêng.
  - **Luôn cho phép phóng to:** chụm hai ngón để phóng to cả trên trang chặn thu phóng.
  - **Giữ màn hình sáng** khi đọc truyện, đọc báo dài.
  - **Chặn video tự phát:** video và âm thanh chỉ chạy khi bấm phát.
- **Cài đặt gọn và khoa học hơn:**
  - Trang **Trang chủ & Tab mới** riêng (nút Home, logo, lối tắt, hình nền), tách khỏi Giao diện.
  - Duyệt web chia rõ: Tab & trang, Đọc & thu phóng, Dịch trang, Bản desktop & User-Agent, Ứng dụng ngoài.
  - Quyền riêng tư chia rõ: Bảo vệ khi duyệt, Mật khẩu, Xóa dữ liệu; bỏ các mục trùng với trang chính.
- **Sửa lỗi:**
  - Nút điều khiển trên thông báo phát nhạc/video bị tính hai lần (bấm +10s tua 20 giây, bấm Tiếp bỏ qua hai mục).
  - Nút Home ở bố cục mặc định không mở trang chủ đã chọn.
- **Yue Voice 1.3.3:** công bố phiên đọc lên đảo động và nhận lệnh điều khiển từ đảo và màn hình khóa.

> **Dành cho người viết tiện ích:** Nếu tiện ích có khai báo `@grant`, hãy khai báo đủ mọi API `GM_*` đang dùng (giống Tampermonkey). Tiện ích không khai báo `@grant` nào vẫn chạy như trước.

---

## Nhật ký thay đổi — `v1.0.5`

- Sửa lỗi không xóa được tiện ích mở rộng / dữ liệu tiện ích trong trang quản lý Tiện ích.
- Cải tiến XHR cùng nguồn (giữ cookie WebView, không gắn header nhận diện WebView ngoài ý muốn, pin đúng chứng chỉ SSL đã chấp nhận) giúp tải chương ổn định trên các trang đọc truyện như `103.82.20.93`.

---

## Nhật ký thay đổi — `v1.0.4`

- Sửa lỗi hộp thoại cập nhật OTA bị tràn màn hình khi dùng font chữ lớn, đảm bảo nút **Cập nhật** luôn hiển thị.
- Nâng cấp xử lý popup chuẩn Chrome: chặn mặc định kèm thông báo cho phép 1 chạm theo từng trang.

---

## Nhật ký thay đổi — `v1.0.3`

- **Chế độ Tablet & Máy gập (`>= 600dp`):** Tự động bật thanh Tab ngang trên đỉnh, tự tải web bản Máy tính và chia Cài đặt 2 cột trên màn hình lớn; tự thu gọn về giao diện điện thoại khi gập lại.
- **Thêm vào màn hình chính:** Ghim trực tiếp trang web ra màn hình chính Android từ **Lưu & Xuất trang** kèm nhận diện icon và đặt tên tùy chỉnh.
- **Nâng cấp Trình chuyển Tab & Độ hoàn thiện UI:** Làm mới thẻ Tab theo mỹ cảm **Yue (Nguyệt Sắc)** hỗ trợ 2 cột dọc, sửa lỗi góc thừa trên hộp thoại/thẻ tab, chạm ngoài để đóng thanh công cụ và thêm màn hình chào mừng lần đầu.
- **Cấu hình trang web & Tốc độ tải:** Bổ sung đầy đủ tùy chọn chuẩn trình duyệt (JavaScript, Pop-up, Bản máy tính mặc định, Do Not Track, Tải ảnh, WebRTC) và nạp thẳng bản Mobile khi không bật Desktop.

---

## Nhật ký thay đổi — `v1.0.2`

- **Trình tải xuống đa luồng trong nền:** Tải song song 4–8 luồng, tạm dừng/tiếp tục/lọc tệp và hiển thị tiến trình đầy đủ trên thanh thông báo.
- **Hệ sinh thái Tiện ích mở rộng hoàn chỉnh:** Bổ sung Kho tiện ích di động, trang Chi tiết tiện ích kèm nút dịch theo yêu cầu, hỗ trợ `GM_*`/`@require`/`@resource` và thực thi `document-start` xuyên CSP.
- **Kho mật khẩu & Tự động điền:** Mã hóa phần cứng `AndroidKeyStore AES-256-GCM`, nhập từ Chrome/Edge/Firefox/Bitwarden/KeePass, hỗ trợ dịch vụ tự động điền bên thứ 3.
- **Tinh chỉnh UI & Trải nghiệm duyệt web:** Cân đối lại 6 bố cục trình duyệt, 3 chế độ menu công cụ 20 nút, Trình chuyển Tab trực quan, tự ẩn thanh công cụ mượt hơn trên trang cuộn nội bộ và mở liên kết liền mạch.
- **Chính sách mã nguồn mở:** Áp dụng giấy phép `TP-NCCL-1.0` kèm `THIRD_PARTY_NOTICES.md`.

---

## Giấy phép & Phát triển

Yue Browser được phát hành miễn phí bởi **Tịch Phong (DCS)** dưới giấy phép **[Tịch Phong Non-Commercial Copyleft License 1.0 (TP-NCCL-1.0)](LICENSE)**:

- **Được phép**: Sử dụng miễn phí bản chính thức, kiểm chứng/học tập mã nguồn, và sửa đổi cho mục đích **phi thương mại**.
- **Bắt buộc mở nguồn (Copyleft)**: Mọi bản sửa đổi/fork khi công bố **phải mở toàn bộ mã nguồn** theo cùng giấy phép `TP-NCCL-1.0` và ghi công **Tịch Phong (DCS)**.
- **Nghiêm cấm**: Bán lại, chèn quảng cáo/SDK kiếm tiền, đóng nguồn bản clone, hoặc dùng tên **Yue Browser / Tịch Phong / DCS**, logo, `vn.tp.yue` và worker backend riêng (`*.tichphong.workers.dev`) cho sản phẩm bên thứ ba.

Chi tiết ghi công thư viện mã nguồn mở và bộ lọc cộng đồng xem tại [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Kho mã nguồn chính thức: [github.com/doccosau/Yue-Browser](https://github.com/doccosau/Yue-Browser)
