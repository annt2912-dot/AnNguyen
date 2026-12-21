# An Nguyên Staff Mobile (`com.annguyen.staff`) — `v1.1.0` (Build 2 · Giai đoạn 2 Hoàn chỉnh)

Ứng dụng bàn làm việc di động nội bộ trên Android dành cho nhân sự **CÔNG TY TNHH TMDV TBYT AN NGUYÊN** (MST: `0317818605`) và pháp nhân liên kết **CÔNG TY TNHH THƯƠNG MẠI QUỐC TẾ NAM THANH** (MST: `0318438162`) sử dụng khi làm việc tại nhà không có máy tính.

---

## 1. Các Tính năng Đã Tích hợp trong Bản `v1.1.0` (`versionCode 2`)

| Nhóm tính năng | Chi tiết kỹ thuật & Nghiệp vụ tại nhà |
| :--- | :--- |
| **1. Thân thiện App Ngân hàng (RASP-Clean)** | **Giữ nguyên đúng 5 quyền cơ bản:** Không dùng `BIND_ACCESSIBILITY_SERVICE`, không dùng `SYSTEM_ALERT_WINDOW`, không dùng `WRITE_SECURE_SETTINGS`, và **không cần quyền `CAMERA` hay `STORAGE`** trong `AndroidManifest.xml`. |
| **2. Mã hóa Phiên & Mở khóa Sinh trắc học** | Khóa phần cứng `AES-256-GCM` trong `AndroidKeyStore`, mở khóa 1 chạm bằng **Vân tay / Khuôn mặt (`BiometricPrompt`)** hoặc **Mã PIN 6 số** (`PBKDF2WithHmacSHA256`), chuyển đổi nhanh 2 pháp nhân **An Nguyên ⇄ Nam Thanh**. |
| **3. Tra cứu `Requests_Queue`, Hợp đồng Lô & Bảo hành Serial (`CsTechLookupActivity`)** | Tìm kiếm tức thì theo mã thiết bị `ANM-...`, tên phòng khám/bệnh viện, MST/ĐVQHNS, mã Hợp đồng Lô `HDL-...` và số Serial `SN-...`; dải 07 thẻ lọc nhanh; xem `Windows ID` / `Mainboard ID`; chép phản hồi Zalo; lập phiếu đề nghị mới tự tách mã từ Clipboard; điều chỉnh giá `[GIA_HD:...]` và bấm **📨 Trình Quản lý duyệt**. |
| **4. Tra cứu MST `Modulo-11` & Chụp Chứng từ Đẩy Google Drive (`DriveVoucherActivity`)** | Kiểm định `Modulo-11` cho MST 10/13 số, MST cá nhân 12 số và Mã ĐVQHNS bệnh viện 7 số, chuẩn hóa `Unicode NFC` tên pháp nhân IN HOA phục vụ xuất hóa đơn KCT. Chụp ảnh BBNT / Tem Serial / Phiếu thu qua Intent hệ thống có kiểm soát (`ApkFileProvider`), tự xoay EXIF & nén JPEG trên RAM (~180–460 KB) hoặc nạp tệp PDF rồi đẩy thẳng vào cây thư mục `Công ty ➔ Năm ➔ Khách hàng` trên Google Drive. |
| **5. Cập nhật Đè OTA `RSA-2048` (`ANMAPK1`)** | Ký cùng chứng chỉ cố định `keystore/annguyen_staff_release.jks` (`SHA-256: 8B5EAD14...0350FAB0`) với bản `v1.0.0`, cho phép nâng cấp cài đè OTA trực tiếp từ `v1.0.0` lên `v1.1.0` mà vẫn giữ nguyên phiên đăng nhập mã hóa và mã PIN 6 số. |

---

## 2. Tải Tệp Cài đặt `AnNguyen_Staff_v1.1.0.apk` & Manifest OTA

Sau khi tiến trình **GitHub Actions (`Build An Nguyen Staff Mobile APK (v1.1.0)`)** hoàn tất:
- **`dist/AnNguyen_Staff_v1.1.0.apk`**: Tệp cài đặt Android `v1.1.0` (`versionCode 2`) đã ký số V1/V2/V3.
- **`dist/LAST_BUILT_STAFF_OTA_MANIFEST_v1.1.0.txt`**: Thông số `SHA-256`, số byte chính xác và chuỗi ký chuẩn `ANMAPK1|com.annguyen.staff|2|1.1.0|<SHA256>|<Bytes>` kèm ghi chú phát hành VI/EN.
- **`dist/ota_release_v1.1.0_metadata.json`**: Bản ghi JSON định danh gói phát hành `v1.1.0` phục vụ kênh `Staff_Apk_Releases`.

---

## 3. Tài khoản Kiểm thử Nội bộ Trước Khi Bật Backend Giai đoạn 4

Khi bật tùy chọn **"Cho phép Đăng nhập Kiểm thử Nội bộ trước GĐ 4"**, dùng mật khẩu mẫu `AnNguyen@2026`:
- `cskh@annguyenmed.vn` — Phân khu **Kinh doanh / CSKH / Kỹ thuật**
- `ketoan@annguyenmed.vn` — Phân khu **Kế toán & Hóa đơn**
- `quanly@annguyenmed.vn` — Phân khu **Quản lý / Ban Giám đốc**
