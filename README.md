# An Nguyên Staff Mobile (`com.annguyen.staff`) — `v1.0.0` (Build 1)

Ứng dụng bàn làm việc di động nội bộ trên Android dành cho nhân sự **CÔNG TY TNHH TMDV TBYT AN NGUYÊN** (MST: `0317818605`) và pháp nhân liên kết **CÔNG TY TNHH THƯƠNG MẠI QUỐC TẾ NAM THANH** (MST: `0318438162`) sử dụng khi làm việc tại nhà không có máy tính.

---

## 1. Đặc điểm Kiến trúc Cốt lõi (Giai đoạn 1 — `v1.0.0`)

| Hạng mục | Thiết kế kỹ thuật đã kiểm định |
| :--- | :--- |
| **Tương thích App Ngân hàng (RASP-Clean)** | **0 quyền nhạy cảm:** Không dùng `BIND_ACCESSIBILITY_SERVICE`, không dùng `SYSTEM_ALERT_WINDOW`, không dùng `WRITE_SECURE_SETTINGS`, không đọc SMS/Danh bạ/Trạng thái cuộc gọi. |
| **Khóa Phiên Phần cứng & Sinh trắc học** | Mã hóa token phiên làm việc bằng khóa phần cứng `AES-256-GCM` trong `AndroidKeyStore`, kết hợp mở khóa nhanh 1 chạm bằng **Vân tay / Khuôn mặt (`BiometricPrompt`)** hoặc **Mã PIN 6 số** (`PBKDF2WithHmacSHA256`, tự xóa phiên khi nhập sai 5 lần, tự khóa sau 5 phút chạy nền). |
| **Đa Vai trò & Đa Pháp nhân** | Phân tách giao diện theo 3 nhóm vai trò (**Kinh doanh · CSKH · Kỹ thuật**, **Kế toán & Hóa đơn**, **Quản lý / Ban Giám đốc**) và chuyển đổi nhanh không gian dữ liệu **An Nguyên ⇄ Nam Thanh**. |
| **Cập nhật OTA Ký số `RSA-2048` (`ANMAPK1`)** | Kênh phát hành độc lập `Staff_Apk_Releases`, bộ đếm chờ lũy tiến `5 + n×5` phút (tối đa 10 lần/ngày kèm đồng hồ `MM:SS`), tải qua HTTPS CDN/GitHub Releases hoặc Google Drive Relay, kiểm định 4 tầng (`PK` header + Dung lượng + `SHA-256` + Chữ ký `RSA-2048` chuẩn `ANMAPK1`), hỗ trợ `Optional` & `Mandatory`, cài đè qua `ApkFileProvider` bằng Keystore cố định `keystore/annguyen_staff_release.jks`. |

---

## 2. Tải Tệp Cài đặt `.apk` Đã Biên dịch Sẵn trên Kho GitHub Này

Sau khi tiến trình **GitHub Actions (`Build An Nguyen Staff Mobile APK`)** chạy hoàn tất (dấu tích xanh `✓`), tệp cài đặt được đồng bộ tự động vào 2 vị trí:

1. **Tải nhanh ngay trên Điện thoại (Tab `Code` ▸ Thư mục `dist/`):**
   - `dist/AnNguyen_Staff_v1.0.0.apk` — Tệp cài đặt Android đã ký số V1/V2/V3 bằng `annguyen_staff_release.jks`.
   - `dist/LAST_BUILT_STAFF_OTA_MANIFEST_v1.0.0.txt` — Bản ghi thông số `SHA-256`, dung lượng byte và chuỗi ký chuẩn `ANMAPK1` để tải lên `AdminPortal.html`.
2. **Tải từ Tab `Actions` ▸ `Artifacts`:**
   - Tệp lẻ `AnNguyen_Staff_v1.0.0.apk` (cấu hình `archive: false`, tải thẳng `.apk` không cần giải nén `.zip`).

---

## 3. Tài khoản Kiểm thử Nội bộ Trước Khi Bật Backend Giai đoạn 4

Khi bật tùy chọn **"Cho phép Đăng nhập Kiểm thử Nội bộ trước GĐ 4"** ở màn hình đăng nhập, sử dụng mật khẩu mẫu `AnNguyen@2026` với 3 tài khoản phân quyền:
- `cskh@annguyenmed.vn` — Phân khu **Kinh doanh / CSKH / Kỹ thuật**
- `ketoan@annguyenmed.vn` — Phân khu **Kế toán & Hóa đơn**
- `quanly@annguyenmed.vn` — Phân khu **Quản lý / Ban Giám đốc**

---

## 4. Cấu hình Khóa Công khai `RSA-2048` Thật qua GitHub Secrets (Tùy chọn)

Để nhúng cứng khóa công khai `annguyen_public.xml` (từ bộ `AnNguyen_LicenseGenerator_v5.0\keys\annguyen_public.xml`) ngay lúc biên dịch trên GitHub:
1. Vào **Settings ▸ Secrets and variables ▸ Actions ▸ New repository secret**.
2. Tạo Secret tên `ANM_RSA_PUBLIC_KEY` và dán nguyên chuỗi `<RSAKeyValue><Modulus>...</Modulus><Exponent>AQAB</Exponent></RSAKeyValue>`.
3. Chạy lại workflow **Build An Nguyen Staff Mobile APK** để nhúng khóa vào tệp `.apk`.
