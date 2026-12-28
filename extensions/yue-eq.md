# Yue EQ — Âm thanh loa ngoài Honor

Yue EQ chỉnh âm thanh cho video và nhạc phát trên trang web, giúp loa ngoài điện thoại nghe dày, rõ và rộng hơn.

Yue EQ được tối ưu cho trải nghiệm xem video và nghe nhạc trực tuyến ngay trên trình duyệt. Để thưởng thức âm thanh ở chất lượng cao nhất, bạn có thể dùng Nhạc Quán Neo – Tịch Phong Nhạc Quán, ứng dụng nghe nhạc chuyên dụng cùng thuộc hệ sinh thái Tịch Phong Thiên Sơn (夕风天山) với Yue Browser.

## Tự nhận biết thiết bị phát

- Yue Browser báo cho Yue EQ biết âm thanh đang phát ra loa điện thoại, loa Bluetooth, tai nghe hay DAC.
- Tai nghe, DAC, âm thanh ô tô và HDMI được giữ âm thuần: preset loa ngoài, Psycho Bass, Âm vòm 3D và bù nghe nhỏ tạm nghỉ, tránh cảm giác chói, ù hay chóng mặt khi đeo tai nghe.
- Âm lượng thông minh, Bù âm lượng và chống rè vẫn hoạt động trên mọi thiết bị.
- Loa Bluetooth mà Android không nhận ra được có thể đánh dấu "Thiết bị Bluetooth này là loa", Yue sẽ nhớ cho lần sau.

## 5 preset cho loa ngoài

- Trầm Lực: tăng mạnh tiếng trầm, hợp nhạc EDM, rap, phim hành động.
- Thanh Ca: làm rõ giọng hát, hợp nhạc ballad, acoustic.
- Linh Tiêu: tăng độ sáng tiếng cao, hợp nhạc không lời, nhạc cụ.
- Hòa Tấu: cân bằng trầm và cao cho nhạc nền, nhạc phim.
- Đàm Thoại: làm rõ giọng nói, hợp podcast, sách nói, tin tức.
- Nguyên Âm: tắt chỉnh âm, giữ âm thanh gốc.
- Tùy chỉnh: hỗ trợ **GEQ 5 / 10 / 13 / 21 băng tần** (resample mượt theo trục log từ 25 Hz đến 16 kHz) và **Parametric EQ 4 băng** (Low-Shelf, LMF Bell, HMF Bell, High-Shelf chỉnh tự do tần số, độ Q và Gain).
- Tự động: chọn preset theo nội dung trang đang phát. Nhạc dùng Trầm Lực, video và phim dùng Hòa Tấu, podcast và tin tức dùng Đàm Thoại. Yue EQ nhận biết dựa trên trang web và tiêu đề video, không dùng AI, không gửi dữ liệu đi đâu.

## Nén đa băng (MBC), Dry Mix, Cân bằng L/R & Preset JSON

- Nén đa băng 3-band MBC: tách riêng 3 dải Trầm / Trung / Cao bằng bộ lọc phân tần (tần số cắt Low/Mid 80–400 Hz và Mid/High 1.2–6 kHz) để kiểm soát động lực sạch mà không làm đục giọng hát.
- Dry Mix (0–100%): pha trộn song song giữa âm gốc và âm đã xử lý EQ/MBC.
- Cân bằng L/R (`StereoPannerNode`): chỉnh lệch trái/phải mượt mà cho tai nghe hoặc loa đôi.
- Nhập / Xuất preset JSON: sao lưu và chia sẻ cấu hình `.yueeq.json`, đồng thời nhập tương thích `.xeq.json`.

## Âm thanh

- Psycho Bass tạo thêm hài âm trầm bậc 2–4 để loa nhỏ nghe như có tiếng bass sâu hơn, kể cả khi nhạc nhỏ, có thanh chỉnh độ mạnh.
- Bộ giới hạn chống vỡ tiếng và tự hạ âm lượng đầu vào khi tăng băng tần, nên tăng trầm mạnh vẫn không bị rè.
- Đồ thị đáp tuyến cho thấy ngay preset đang tăng hay giảm vùng tần số nào.

## Âm vòm 3D

- Mở rộng âm trường stereo, thêm độ vang và độ sâu tiếng trầm, theo bộ âm vòm 3D của Nhạc Quán.
- 14 kiểu không gian chia 3 nhóm: Âm nhạc (Âm nhạc, Cổ điển, Mạnh mẽ, Giọng hát, Rock, Pop), Phim & game (Phim ảnh, Rạp phim, Bao quanh, Vòm phía trước, Trò chơi), Giọng & chi tiết (Podcast, Rõ nét, Sáng cao).
- Tự chỉnh độ rộng và chọn không gian vang: phòng nhỏ, phòng vừa, phòng lớn, sảnh vừa, sảnh lớn, tấm vang.
- Khi bật Âm vòm 3D, Yue EQ dùng đường cong EQ riêng của kiểu không gian đó thay cho preset loa ngoài.

## Âm lượng và chống rè

- Âm lượng thông minh: đo độ to của từng video, bài nhạc theo chuẩn LUFS (ITU-R BS.1770) rồi đưa về cùng mức −14 LUFS, để YouTube, TikTok hay trang tin nghe đều tai. Khi chuyển sang video mới, mức cũ được giữ cho tới khi đo xong nên không bị hụt tiếng.
- Bù khi nghe nhỏ (ISO 226): nghe ở âm lượng thấp tai sẽ hụt trầm và cao trước, Yue EQ bù lại theo âm lượng máy, chỉ trên loa.
- Bù âm lượng +2,5, +4,5, +7 hoặc +10 dB cho video và bản thu nhỏ tiếng.
- Chống rè đỉnh True Peak: giữ đỉnh dưới −0,8 dB, dò cả đỉnh nằm giữa các mẫu bằng cách lấy mẫu 4 lần, nên tăng bass, EQ hay âm lượng vẫn không bị vỡ tiếng.
- Bảng chỉnh âm hiện trực tiếp mức đỉnh và mức đang giảm.

## Cách dùng

- Nút EQ nổi hiện ra khi trang có âm thanh. Chạm vào để mở bảng chỉnh âm.
- Bảng chỉnh âm trượt lên và hiện dần, kéo xuống để đóng.
- Có thể tắt EQ riêng cho từng trang web, hoặc bật tắt nhanh trong menu tiện ích.
- Cài đặt được lưu và áp dụng cho mọi trang, kể cả trình phát nhúng trong trang.
- Giao diện tự theo màu và chế độ sáng, tối của Yue Browser.

## Lưu ý

- Một số trang phát âm thanh từ máy chủ khác mà không cho phép xử lý (CORS). Khi đó Yue EQ bỏ qua trang đó để không làm mất tiếng.
- Một số trang chặn bộ xử lý True Peak. Khi đó Yue EQ tự chuyển sang bộ giới hạn dự phòng, vẫn chống vỡ tiếng nhưng không dò đỉnh giữa các mẫu.
