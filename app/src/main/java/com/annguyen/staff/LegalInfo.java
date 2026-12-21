package com.annguyen.staff;

/**
 * Thong tin phap nhan chuan hoa phuc vu Ban lam viec di dong da phap nhan
 * (An Nguyen & Nam Thanh) va Thong bao Bao mat Noi bo.
 */
public final class LegalInfo {

    public static final String ENTITY_CODE_AN_NGUYEN = "AN_NGUYEN";
    public static final String ENTITY_CODE_NAM_THANH = "NAM_THANH";

    public static final String AN_COMPANY_NAME_VI = "CÔNG TY TNHH TMDV TBYT AN NGUYÊN";
    public static final String AN_COMPANY_NAME_EN = "AN NGUYEN TMDV TBYT COMPANY LIMITED";
    public static final String AN_SHORT_NAME = "An Nguyên";
    public static final String AN_TAX_ID = "0317818605";
    public static final String AN_REGISTERED_ADDRESS = "Số 82 Đường số 8, Phường Linh Xuân, Thành phố Hồ Chí Minh, Việt Nam";
    public static final String AN_BUSINESS_LOCATION = "138 Nguyễn Hoàng, Phường Bình Trưng, Thành phố Hồ Chí Minh";
    public static final String AN_LEGAL_REP_VI = "Bà Nguyễn Thị Ngọc Điệp — Giám đốc";
    public static final String AN_LEGAL_REP_EN = "Ms. Nguyen Thi Ngoc Diep — Director";
    public static final String AN_HOTLINE = "0359 061 018";
    public static final String AN_EMAIL_INFO = "info@annguyenmed.vn";
    public static final String AN_EMAIL_INVOICE = "invoice@annguyenmed.vn";
    public static final String AN_BANK_SUMMARY = "TK 359061018 — ACB (PGD Nguyễn Trãi) · MB Bank (CN Kỳ Đồng)";

    public static final String NT_COMPANY_NAME_VI = "CÔNG TY TNHH THƯƠNG MẠI QUỐC TẾ NAM THANH";
    public static final String NT_SHORT_NAME = "Nam Thanh";
    public static final String NT_TAX_ID = "0318438162";
    public static final String NT_REGISTERED_ADDRESS = "Số 14 Đường số 12, Phường Tam Bình, Thành phố Hồ Chí Minh, Việt Nam";
    public static final String NT_LEGAL_REP_VI = "Ông Nguyễn Văn Nam — Giám đốc";
    public static final String NT_HOTLINE = "0363 155 969";
    public static final String NT_EMAIL_INVOICE = "inv.namthanh@gmail.com";
    public static final String NT_BANK_SUMMARY = "TK 363155969 — MB Bank (CN An Phú)";

    private LegalInfo() {}

    public static String normalizeEntityCode(String code) {
        if (ENTITY_CODE_NAM_THANH.equalsIgnoreCase(code)) {
            return ENTITY_CODE_NAM_THANH;
        }
        return ENTITY_CODE_AN_NGUYEN;
    }

    public static String getEntityDisplayName(String entityCode) {
        if (ENTITY_CODE_NAM_THANH.equalsIgnoreCase(entityCode)) {
            return NT_COMPANY_NAME_VI;
        }
        return AN_COMPANY_NAME_VI;
    }

    public static String getEntityShortName(String entityCode) {
        if (ENTITY_CODE_NAM_THANH.equalsIgnoreCase(entityCode)) {
            return NT_SHORT_NAME;
        }
        return AN_SHORT_NAME;
    }

    public static String getEntityTaxId(String entityCode) {
        if (ENTITY_CODE_NAM_THANH.equalsIgnoreCase(entityCode)) {
            return NT_TAX_ID;
        }
        return AN_TAX_ID;
    }

    public static String getEntityBankSummary(String entityCode) {
        if (ENTITY_CODE_NAM_THANH.equalsIgnoreCase(entityCode)) {
            return NT_BANK_SUMMARY;
        }
        return AN_BANK_SUMMARY;
    }

    public static String buildEntityHeaderBadge(String entityCode) {
        if (ENTITY_CODE_NAM_THANH.equalsIgnoreCase(entityCode)) {
            return NT_SHORT_NAME + " · MST " + NT_TAX_ID;
        }
        return AN_SHORT_NAME + " · MST " + AN_TAX_ID;
    }

    public static String buildInternalNoticeText(boolean isEn) {
        if (isEn) {
            return "INTERNAL STAFF APPLICATION (REV " + StaffConfig.APP_SEMVER + ")\n"
                    + "Owner: " + AN_COMPANY_NAME_VI + " (" + AN_COMPANY_NAME_EN + ")\n"
                    + "Tax ID: " + AN_TAX_ID + "\n"
                    + "Registered Office: " + AN_REGISTERED_ADDRESS + "\n"
                    + "Business Location: " + AN_BUSINESS_LOCATION + "\n"
                    + "Representative: " + AN_LEGAL_REP_EN + "\n"
                    + "Support & IT: " + AN_HOTLINE + " | " + AN_EMAIL_INFO + "\n\n"
                    + "SECURITY & BANKING-SAFE ARCHITECTURE:\n"
                    + "• Uses zero Accessibility, Screen-Overlay, Camera, or Storage permissions for smooth coexistence with personal Mobile Banking apps.\n• Voucher photos (BBNT / Serial) are captured via scoped system Intent, compressed on RAM, and routed straight into Entity -> Year -> Customer on Google Drive.\n"
                    + "• Session tokens are encrypted inside hardware-backed AndroidKeyStore (AES-256-GCM) and gated by Biometric / 6-digit PIN.\n"
                    + "• OTA updates are isolated on channel Staff_Apk_Releases and verified with SHA-256 + RSA-2048 (ANMAPK1) before installation.";
        }
        return "ỨNG DỤNG NỘI BỘ NHÂN VIÊN AN NGUYÊN (BẢN " + StaffConfig.APP_SEMVER + ")\n"
                + "Đơn vị chủ quản: " + AN_COMPANY_NAME_VI + "\n"
                + "Tên giao dịch quốc tế: " + AN_COMPANY_NAME_EN + "\n"
                + "Mã số doanh nghiệp: " + AN_TAX_ID + "\n"
                + "Trụ sở đăng ký: " + AN_REGISTERED_ADDRESS + "\n"
                + "Địa điểm kinh doanh: " + AN_BUSINESS_LOCATION + "\n"
                + "Đại diện pháp luật: " + AN_LEGAL_REP_VI + "\n"
                + "Hotline / Email: " + AN_HOTLINE + " | " + AN_EMAIL_INFO + "\n\n"
                + "TIÊU CHUẨN BẢO MẬT & TƯƠNG THÍCH ĐIỆN THOẠI CÁ NHÂN:\n"
                + "• Không sử dụng quyền Trợ năng (Accessibility), Vẽ đè màn hình (Overlay), Camera hay Đọc bộ nhớ, thân thiện khi cài chung với ứng dụng Ngân hàng.\n• Ảnh chụp BBNT / Tem Serial gọi qua Intent hệ thống có kiểm soát, tự nén JPEG trên RAM và đẩy thẳng vào cây thư mục Công ty -> Năm -> Khách hàng trên Google Drive.\n"
                + "• Mã phiên làm việc được mã hóa bằng khóa phần cứng AndroidKeyStore (AES-256-GCM) kết hợp mở khóa Vân tay / Khuôn mặt hoặc PIN 6 số.\n"
                + "• Kênh cập nhật OTA riêng biệt (Staff_Apk_Releases) kiểm định SHA-256 và chữ ký số RSA-2048 (ANMAPK1) trước khi cài đè.";
    }
}
