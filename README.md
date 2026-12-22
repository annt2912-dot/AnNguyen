# An Nguyên Staff Mobile (`com.annguyen.staff`) — Bản Chính thức `v1.5.0_Official` (`versionCode 7`)

Ứng dụng Android Native nội bộ kết nối đồng bộ đầu-cuối với Backend Google Apps Script (`StaffMobileBackend.gs` + `Code.gs`) của:
* **Pháp nhân chủ quản:** **CÔNG TY TNHH TMDV TBYT AN NGUYÊN** (`MST: 0317818605` · Trụ sở: Số 82 Đường số 8, Phường Linh Xuân, TP.HCM · ĐĐKD: 138 Nguyễn Hoàng, Phường Bình Trưng, TP.HCM)
* **Pháp nhân liên kết:** **CÔNG TY TNHH THƯƠNG MẠI QUỐC TẾ NAM THANH** (`MST: 0318438162` · Trụ sở: Số 14 Đường số 12, Phường Tam Bình, TP.HCM)

## Điểm nhấn Kiến trúc Bản Chính thức `v1.5.0_Official` (`Build 7`)
1. **Nhúng Cố định Khóa Công khai RSA-2048 Thật của Công ty (`SHA256-16: 9752A2B926D29448`):**
   * Đã nhúng cứng khóa công khai `annguyen_public.xml` (khớp với `SEALED_ANM4_KEYBUNDLE` trên Google Apps Script và Phần mềm Bảng Thị Lực Số) trực tiếp vào `StaffConfig.java` và `keystore/annguyen_public.xml`.
   * Không cần nhập thủ công khóa khi chạy GitHub Actions; gói APK xuất ra khớp sẵn chữ ký số `ANMAPK1` trên trang `?view=staff_admin`.
2. **Giao diện Bàn làm việc Tinh gọn (0 Thẻ OTA Thủ công) & Tự động Kiểm tra Ngầm Giờ Chẵn:**
   * Đã gỡ bỏ ô `Trung tâm Cập nhật OTA` thủ công và bộ đếm ngược trên màn hình Bàn làm việc chính.
   * Tự động kiểm tra cập nhật chạy ngầm mỗi **02 giờ/lần** tính đúng theo mốc **giờ chẵn địa phương** (`00:00, 02:00, 04:00, 06:00, 08:00, 10:00, 12:00, 14:00, 16:00, 18:00, 20:00, 22:00`) qua `OtaEvenHourJobService` (`JobScheduler`) + `OtaBootReceiver` và luồng nền `otaExecutor` độc lập.
3. **Hộp thoại Hệ điều hành Hỏi Cấp Quyền Cơ bản Khi Mở Ứng dụng (An toàn App Ngân hàng):**
   * Ngay khi mở ứng dụng lần đầu, hệ điều hành Android tự động hiển thị hộp thoại chuẩn xin cấp 3 nhóm quyền cơ bản: **Thông báo** (`POST_NOTIFICATIONS`), **Máy ảnh** (`CAMERA`) và **Ảnh chứng từ** (`READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE` `maxSdkVersion=32`).
   * Không sử dụng `BIND_ACCESSIBILITY_SERVICE`, `SYSTEM_ALERT_WINDOW` hay `MANAGE_EXTERNAL_STORAGE`.
