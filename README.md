# An Nguyên Staff Mobile (`com.annguyen.staff`) — Bản Chính thức `v1.4.0_Official` (`versionCode 6`)

Ứng dụng Android Native nội bộ kết nối đồng bộ đầu-cuối với Backend Google Apps Script (`StaffMobileBackend.gs` + `Code.gs`) của:
* **Pháp nhân chủ quản:** **CÔNG TY TNHH TMDV TBYT AN NGUYÊN** (`MST: 0317818605` · Trụ sở: Số 82 Đường số 8, Phường Linh Xuân, TP.HCM · ĐĐKD: 138 Nguyễn Hoàng, Phường Bình Trưng, TP.HCM)
* **Pháp nhân liên kết:** **CÔNG TY TNHH THƯƠNG MẠI QUỐC TẾ NAM THANH** (`MST: 0318438162` · Trụ sở: Số 14 Đường số 12, Phường Tam Bình, TP.HCM)

## Điểm nhấn Kiến trúc Bản Chính thức `v1.4.0_Official` (`Build 6`)
1. **Thân thiện với Ứng dụng Ngân hàng trên Điện thoại Cá nhân:** Giữ nguyên đúng 5 quyền cơ bản (`INTERNET`, `ACCESS_NETWORK_STATE`, `USE_BIOMETRIC`, `USE_FINGERPRINT`, `REQUEST_INSTALL_PACKAGES`); `0` Accessibility, `0` Overlay, `0` Camera/Storage permissions.
2. **Đồng bộ Toàn diện với Backend Giai đoạn 4 (`StaffMobileBackend.gs`):**
   * Quản lý tài khoản nhân viên (`Staff_Accounts`), thu hồi thiết bị/phiên từ xa tức thì (`Staff_Devices_Sessions` -> `SESSION_REVOKED`) và ghi vết kiểm toán (`Audit_Logs`).
   * Kênh cập nhật OTA riêng biệt `Staff_Apk_Releases` xác thực `SHA-256` + chữ ký `RSA-2048` (`ANMAPK1|com.annguyen.staff|6|1.4.0|<SHA256>|<Bytes>`), tự động chuyển mọi bản APK cũ sang `ARCHIVED`.
   * Hợp nhất đầy đủ 3 phân khu nhân sự: **Kinh doanh / CSKH / Kỹ thuật**, **Kế toán & Hóa đơn KCT (`einvoice.com.vn`)**, và **Ban Giám đốc Ký số PIN `ANM4` + Cổng Web Hợp đồng Word A4**.
