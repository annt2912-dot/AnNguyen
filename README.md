# An Nguyên Staff Mobile (`com.annguyen.staff`) — Giai đoạn 2.3 (`v1.1.0` · Build 2)

Đơn vị chủ quản: **CÔNG TY TNHH TMDV TBYT AN NGUYÊN** (MST: `0317818605`)  
Pháp nhân liên kết trên Bàn làm việc: **CÔNG TY TNHH THƯƠNG MẠI QUỐC TẾ NAM THANH** (MST: `0318438162`)

## Tổng hợp Hạ tầng Nghiệp vụ Lũy kế đến Giai đoạn 2.3 (`v1.1.0`)
1. **Giai đoạn 2.1 — Mô hình Dữ liệu `StaffModels.java` & Giao thức `RelayApiClient.java` (`versionCode 2`):**
   - Chuẩn hóa tiếng Việt Unicode NFC, mã thiết bị `ANM-...`, thẻ giá `[GIA_HD:...]`, kiểm định `Modulo-11` cho MST 10/13 số, MST cá nhân 12 số và Mã ĐVQHNS 7 số.
2. **Giai đoạn 2.2 — Tra cứu Hàng đợi `Requests_Queue`, Hợp đồng Lô, Bảo hành Serial & Trình Quản lý duyệt (`CsTechLookupActivity.java`):**
   - Tìm kiếm tức thì, dải 07 thẻ lọc nhanh, chép phản hồi Zalo, tạo phiếu đề nghị mới và trình hồ sơ vướng mắc vào Hộp việc Quản lý.
3. **Giai đoạn 2.3 — Tra cứu Chuẩn hóa MST & Chụp/Đẩy Chứng từ BBNT lên Cây Thư mục Google Drive (`DriveVoucherActivity.java` & `ApkFileProvider.java`):**
   - **Giữ nguyên 5 quyền cơ bản an toàn Ngân hàng:** Mở rộng `ApkFileProvider` hỗ trợ vùng đệm tạm `cache/camera_capture/*.jpg` cấp quyền ghi URI một lần cho trình Camera hệ thống (`ACTION_IMAGE_CAPTURE`) và trình chọn tệp (`ACTION_GET_CONTENT`), không cần xin quyền `CAMERA` hay `READ/WRITE_EXTERNAL_STORAGE`.
   - **Tab 1 — Tra cứu & Chuẩn hóa MST / ĐVQHNS:** Tự tách mã số từ tin nhắn Zalo, kiểm tra `Modulo-11`, điền Tên pháp nhân IN HOA chuẩn `NFC` & Địa chỉ thuế, chép khối xuất hóa đơn KCT hoặc chuyển thẳng sang Tab 2 để lưu chứng từ cho đơn vị đó.
   - **Tab 2 — Chụp BBNT / Tem Serial đẩy thẳng Google Drive:** Chọn nhanh khách hàng từ hồ sơ đang mở, tự động xoay thẳng ảnh theo EXIF (`ExifInterface`), thu phóng về cạnh dài tối đa `1800 px` và nén `JPEG` thích ứng ngay trên RAM (thường còn khoảng 180–460 KB, rõ nét chữ chứng từ A4 & số Serial) hoặc nạp tệp `.pdf`, xem trước trực tiếp đường dẫn cây thư mục `Công ty ➔ Năm ➔ Khách hàng` và đẩy lên Google Drive.
