# An Nguyên Staff Mobile (`com.annguyen.staff`) — Bản Chính thức `v1.5.0_Official` (`versionCode 7`)

Ứng dụng Android Native nội bộ kết nối đồng bộ đầu-cuối với Backend Google Apps Script (`StaffMobileBackend.gs` + `Code.gs`) của:
* **Pháp nhân chủ quản:** **CÔNG TY TNHH TMDV TBYT AN NGUYÊN** (`MST: 0317818605` · Trụ sở: Số 82 Đường số 8, Phường Linh Xuân, TP.HCM · ĐĐKD: 138 Nguyễn Hoàng, Phường Bình Trưng, TP.HCM)
* **Pháp nhân liên kết:** **CÔNG TY TNHH THƯƠNG MẠI QUỐC TẾ NAM THANH** (`MST: 0318438162` · Trụ sở: Số 14 Đường số 12, Phường Tam Bình, TP.HCM)

## Điểm nhấn Kiến trúc Bản Chính thức `v1.5.0_Official` (`Build 7`)
1. **Giao diện Bàn làm việc Tinh gọn (0 Thẻ OTA Thủ công) & Tự động Kiểm tra Ngầm Giờ Chẵn:**
   * Đã gỡ bỏ ô `Trung tâm Cập nhật OTA` thủ công và bộ đếm ngược trên màn hình Bàn làm việc chính.
   * Tự động kiểm tra cập nhật chạy ngầm mỗi **02 giờ/lần** tính đúng theo mốc **giờ chẵn địa phương** (`00:00, 02:00, 04:00, 06:00, 08:00, 10:00, 12:00, 14:00, 16:00, 18:00, 20:00, 22:00`) qua `OtaEvenHourJobService` (`JobScheduler`) + `OtaBootReceiver` và luồng nền `otaExecutor` độc lập.
   * Khi phát hiện bản phát hành mới hợp lệ trên kênh `Staff_Apk_Releases` (khớp `SHA-256` & chữ ký số `RSA-2048` chuẩn `ANMAPK1`), hệ thống đẩy Thông báo hệ thống hoặc hiển thị hộp thoại nâng cấp gọn nhẹ.
2. **Hộp thoại Hệ điều hành Hỏi Cấp Quyền Cơ bản Khi Mở Ứng dụng (An toàn App Ngân hàng):**
   * Ngay khi mở ứng dụng lần đầu, hệ điều hành Android tự động hiển thị hộp thoại chuẩn xin cấp 3 nhóm quyền cơ bản: **Thông báo** (`POST_NOTIFICATIONS`), **Máy ảnh** (`CAMERA` chụp BBNT & Tem Serial) và **Ảnh chứng từ** (`READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE` `maxSdkVersion=32`).
   * Không sử dụng `BIND_ACCESSIBILITY_SERVICE`, `SYSTEM_ALERT_WINDOW` hay `MANAGE_EXTERNAL_STORAGE` — tương thích an toàn với các ứng dụng Mobile Banking trên điện thoại cá nhân.
3. **Hỗ trợ Nhúng Cố định Khóa Công khai `annguyen_public.xml` ngay trên GitHub Actions:**
   * Dán nội dung `annguyen_public.xml` **1 lần** vào ô **`anm_rsa_public_key`** khi bấm **Run workflow** trên tab **Actions** (hoặc lưu vào `keystore/annguyen_public.xml` / Secret `ANM_RSA_PUBLIC_KEY`), GitHub Actions tự động nhúng cứng vào `StaffConfig.java` và lưu cố định vào kho mã nguồn cho các đợt build về sau.
