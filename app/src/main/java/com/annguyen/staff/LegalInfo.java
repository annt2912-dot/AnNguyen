package com.annguyen.staff;

/**
 * Thong tin phap nhan chuan hoa phuc vu Ban lam viec di dong da phap nhan
 * (An Nguyen & Nam Thanh) va Thong bao Bao mat Noi bo v2.0.0 (An sach thong tin OTA / Relay).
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
            return "INTERNAL STAFF APPLICATION (v" + StaffConfig.APP_SEMVER + ")\n"
                    + "Owner: " + AN_COMPANY_NAME_VI + " (" + AN_COMPANY_NAME_EN + ")\n"
                    + "Tax ID: " + AN_TAX_ID + "\n"
                    + "Registered Office: " + AN_REGISTERED_ADDRESS + "\n"
                    + "Business Location: " + AN_BUSINESS_LOCATION + "\n"
                    + "Representative: " + AN_LEGAL_REP_EN + "\n"
                    + "Support & IT: " + AN_HOTLINE + " | " + AN_EMAIL_INFO + "\n\n"
                    + "SECURITY & LOCAL WORKSTATION ARCHITECTURE:\n"
                    + "• Uses zero Accessibility or Screen-Overlay permissions for smooth coexistence with Mobile Banking apps.\n"
                    + "• Company Mail (@annguyenmed.vn) is preloaded locally for 15 days; all other business resources are cached encrypted (AES-256-GCM) for a 30-day lifecycle.\n"
                    + "• Software versions are checked silently every 4 hours and cryptographically verified (SHA-2048/SHA-256) before installation.";
        }
        return "ỨNG DỤNG NỘI BỘ NHÂN VIÊN AN NGUYÊN (BẢN v" + StaffConfig.APP_SEMVER + ")\n"
                + "Đơn vị chủ quản: " + AN_COMPANY_NAME_VI + "\n"
                + "Tên giao dịch quốc tế: " + AN_COMPANY_NAME_EN + "\n"
                + "Mã số doanh nghiệp: " + AN_TAX_ID + "\n"
                + "Trụ sở đăng ký: " + AN_REGISTERED_ADDRESS + "\n"
                + "Địa điểm kinh doanh: " + AN_BUSINESS_LOCATION + "\n"
                + "Đại diện pháp luật: " + AN_LEGAL_REP_VI + "\n"
                + "Hotline / Email: " + AN_HOTLINE + " | " + AN_EMAIL_INFO + "\n\n"
                + "TIÊU CHUẨN BẢO MẬT & CƠ SỞ DỮ LIỆU TẠM TRÊN ĐIỆN THOẠI:\n"
                + "• Không sử dụng quyền Trợ năng (Accessibility) hay Vẽ đè màn hình (Overlay), tương thích an toàn với ứng dụng Ngân hàng.\n"
                + "• Mail công ty (@annguyenmed.vn) được tải sẵn 15 ngày trên máy; toàn bộ dữ liệu phân khu và tệp tài nguyên khác được mã hóa AES-256-GCM lưu tạm trong vòng đời 1 tháng (30 ngày) để mở nhanh khi đăng nhập.\n"
                + "• Tự động kiểm tra phiên bản phần mềm mới chạy ngầm mỗi 4 tiếng và kiểm định chữ ký số bảo mật RSA-2048 trước khi nâng cấp.";
    }
}
