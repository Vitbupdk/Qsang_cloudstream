# Qsang Cloudstream Repository

Kho extension Cloudstream tiếng Việt — Phim, Hoạt hình 3D Trung Quốc, Vietsub & Thuyết Minh (port từ `Qsang_vbook`).

## Cài đặt trên Cloudstream (Android TV / Điện thoại)

1. Mở ứng dụng **Cloudstream** → vào **Settings (Cài đặt)** → **Extensions (Tiện ích mở rộng)** → **Add repository (Thêm kho lưu trữ)**.
2. Nhập đường dẫn sau vào ô **Repository URL**:
   ```
   https://raw.githubusercontent.com/qsang2025/Qsang_cloudstream/master/repo.json
   ```
3. Nhấn **Add (Thêm)** và cài đặt các nguồn phim trong danh sách.

## Danh sách nguồn phim hiện có

| Tên nguồn | Mô tả | Trạng thái |
| :--- | :--- | :--- |
| **HHKUNGFU** (`HhkungfuProvider`) | Hoạt hình 3D Kungfu Trung Quốc Vietsub & Thuyết Minh (`hhkungfu.ee` + PhimAPI HLS + HHTQ HD) | Hoạt động |
| **HoatHinh3D** (`HoatHinh3dProvider`) | Hoạt hình 3D Trung Quốc Vietsub & Thuyết Minh (`hoathinh3d.ee` + PhimAPI HLS + HHTQ HD) | Hoạt động |
| **HHTQ 4K** (`HhtqShProvider`) | Hoạt hình Trung Quốc 4K (`hhtq.sh` + PhimAPI HLS + HHTQ HD) | Hoạt động |
| **HHPanda** (`HhpandaProvider`) | Hoạt hình 3D Trung Quốc (`hhpanda.st` + PhimAPI HLS + HHTQ HD) | Hoạt động |
| **HHTQ Vietsub** (`HhtqVietsubProvider`) | Hoạt hình Trung Quốc Vietsub (`hhtq.press` + `tenmienphu68.lol` MP4 + `stream-bootstrap` HLS + PhimAPI fallback) | Hoạt động |
| **KKPhim** (`KkphimProvider`) | Kho phim & hoạt hình tổng hợp Vietsub & Thuyết Minh (`phimapi.com` Native HLS) | Hoạt động |
| **YanHH3D** (`Yanhh3dProvider`) | Hoạt hình 3D & AI Trung Quốc (`yanhh3d.baby` — Streamrpt HLS, FB MP4 & PhimAPI/HHTQ fallback) | Hoạt động |
| **HH3D** (`Hh3dProvider`) | Hoạt hình 3D Trung Quốc Vietsub (`hh3d.ad` Direct HLS + PhimAPI/HHTQ fallback) | Hoạt động |
| **HHTQ IO** (`HhtqIoProvider`) | Hoạt hình Trung Quốc 3D (`hhtq.io` YanHH3D Embed Decoder + PhimAPI/HHTQ fallback) | Hoạt động |
| **HHHTQ** (`HhhtqProvider`) | Hoạt hình Trung Quốc Vietsub (`hhhtq.team` — Dailymotion, Archive.org MP4 & PhimAPI/HHTQ HLS fallback) | Hoạt động |
| **Hoạt Hình AI YouTube** (`HoathinhAiYtProvider`) | Hoạt hình AI Trung Quốc dài tập trên YouTube (Playlist, Bản Full >= 20 phút, Marathon, Kênh tuyển chọn, fMP4 HLS & Phụ đề Tiếng Việt) | Hoạt động |
