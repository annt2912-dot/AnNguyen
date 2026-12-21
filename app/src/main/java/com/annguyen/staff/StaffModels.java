package com.annguyen.staff;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mo hinh Du lieu Nghiep vu Kinh doanh - CSKH - Ky thuat (Giai doan 2.1 - v1.1.0):
 * - Chuan hoa Unicode NFC cho tieng Viet, ma thiet bi ANM-XXXX-XXXX-XXXX, the [GIA_HD:...].
 * - Kiem dinh cau truc & checksum Modulo-11 cho Ma so thue DN (10/13 so), MST Ca nhan CCCD (12 so)
 *   va Ma DVQHNS (7 so) cua Benh vien / Trung tam Y te cong lap.
 * - Parser JSON an toan (0 thu vien ngoai) cho Requests_Queue, Trial_Registry,
 *   Batch_Contracts (Hop dong Lo), Serial_Warranty_Registry va luong day chung tu Google Drive.
 */
public final class StaffModels {

    // Goi ban quyen Bang Thi Luc So An Nguyen (KCT)
    public static final String TIER_BASIC = "BASIC";
    public static final String TIER_PRO1 = "PRO1";
    public static final String TIER_PRO2 = "PRO2";

    // Phan loai yeu cau trong Requests_Queue
    public static final String REQ_TYPE_NEW = "NEW";
    public static final String REQ_TYPE_UPGRADE = "UPGRADE";
    public static final String REQ_TYPE_RENEW = "RENEW";
    public static final String REQ_TYPE_REPLACE_PC = "REPLACE_PC";
    public static final String REQ_TYPE_BATCH_SEAT = "BATCH_SEAT";

    // Trang thai ho so trong Requests_Queue
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_WAITING_PAYMENT = "WAITING_PAYMENT";
    public static final String STATUS_ESCALATED_MANAGER = "ESCALATED_MANAGER";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REVOKED_REPLACED = "REVOKED_REPLACED";
    public static final String STATUS_REJECTED = "REJECTED";

    // Phan loai chung tu day len cay thu muc Google Drive (Cong ty -> Nam -> Khach hang)
    public static final String VOUCHER_BBNT = "BBNT_BAN_GIAO";
    public static final String VOUCHER_SERIAL = "TEM_SERIAL_TBYT";
    public static final String VOUCHER_PAYMENT = "PHIEU_THU_UNC";
    public static final String VOUCHER_CONTRACT = "HOP_DONG_KY";
    public static final String VOUCHER_WARRANTY = "HO_SO_BAO_HANH";

    // Phan loai ket qua kiem tra Ma so thue / Ma DVQHNS
    public static final String TAX_KIND_ENTERPRISE_10 = "MST_DN_10";
    public static final String TAX_KIND_BRANCH_13 = "MST_CN_13";
    public static final String TAX_KIND_DVQHNS_7 = "MA_DVQHNS_7";
    public static final String TAX_KIND_PERSONAL_12 = "MST_CCCD_12";
    public static final String TAX_KIND_INVALID = "INVALID";

    private static final int[] VN_MST_WEIGHTS = new int[]{31, 29, 23, 19, 17, 13, 7, 5, 3};
    private static final Pattern DEVICE_CODE_PATTERN =
            Pattern.compile("(ANM-[A-F0-9]{4}-[A-F0-9]{4}-[A-F0-9]{4})", Pattern.CASE_INSENSITIVE);
    private static final Pattern GIA_HD_TAG_PATTERN =
            Pattern.compile("\\[GIA_HD\\s*:\\s*([0-9.,_]+)\\]", Pattern.CASE_INSENSITIVE);

    private StaffModels() {}

    // =========================================================================
    // 1. Unicode NFC, Device Code, VND Price Tag & Tax ID Validators
    // =========================================================================
    public static String normalizeNfc(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw
                .replace("\u200B", "")
                .replace("\u200C", "")
                .replace("\u200D", "")
                .replace("\uFEFF", "")
                .replace('\r', ' ')
                .replace('\n', ' ')
                .trim();
        if (cleaned.isEmpty()) {
            return "";
        }
        return Normalizer.normalize(cleaned, Normalizer.Form.NFC);
    }

    public static String normalizeMultilineNfc(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw
                .replace("\u200B", "")
                .replace("\u200C", "")
                .replace("\u200D", "")
                .replace("\uFEFF", "")
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .trim();
        if (cleaned.isEmpty()) {
            return "";
        }
        return Normalizer.normalize(cleaned, Normalizer.Form.NFC);
    }

    public static String normalizeDeviceCode(String raw) {
        if (raw == null) {
            return "";
        }
        String upper = raw.trim().toUpperCase(Locale.US);
        Matcher m = DEVICE_CODE_PATTERN.matcher(upper);
        if (m.find()) {
            return m.group(1).toUpperCase(Locale.US);
        }
        return upper.replaceAll("[^A-Z0-9-]", "");
    }

    public static boolean isValidAnNguyenDeviceCode(String code) {
        if (code == null) {
            return false;
        }
        return DEVICE_CODE_PATTERN.matcher(code.trim()).matches();
    }

    public static String normalizeTier(String raw) {
        if (raw == null) {
            return TIER_BASIC;
        }
        String u = raw.trim().toUpperCase(Locale.US);
        if (u.contains("PRO2") || u.contains("FULL") || u.contains("NÂNG CAO 2") || u.contains("NANG CAO 2")) {
            return TIER_PRO2;
        }
        if (u.contains("PRO1") || u.contains("NÂNG CAO 1") || u.contains("NANG CAO 1")) {
            return TIER_PRO1;
        }
        return TIER_BASIC;
    }

    public static String getTierDisplayName(String tier, boolean isEn) {
        String norm = normalizeTier(tier);
        if (TIER_PRO2.equals(norm)) {
            return isEn ? "Advanced 2 (PRO2 — Full Suite)" : "Nâng cao 2 (PRO2 — Trọn bộ)";
        }
        if (TIER_PRO1.equals(norm)) {
            return isEn ? "Advanced 1 (PRO1)" : "Nâng cao 1 (PRO1)";
        }
        return isEn ? "Basic Clinical (BASIC)" : "Cơ bản (BASIC)";
    }

    public static long getSuggestedKctPriceVnd(String tier, String expiryPolicy) {
        String normTier = normalizeTier(tier);
        String exp = expiryPolicy == null ? "PERPETUAL" : expiryPolicy.trim().toUpperCase(Locale.US);
        boolean isAnnual = exp.startsWith("1Y") || exp.contains("365") || exp.contains("1_YEAR");
        if (TIER_PRO2.equals(normTier)) {
            return isAnnual ? 6000000L : 14000000L;
        }
        if (TIER_PRO1.equals(normTier)) {
            return isAnnual ? 3500000L : 8000000L;
        }
        return isAnnual ? 1500000L : 4000000L;
    }

    public static String formatVnd(long amountVnd, boolean isEn) {
        boolean neg = amountVnd < 0L;
        long abs = Math.abs(amountVnd);
        String digits = Long.toString(abs);
        StringBuilder sb = new StringBuilder();
        char sep = isEn ? ',' : '.';
        int len = digits.length();
        for (int i = 0; i < len; i++) {
            if (i > 0 && (len - i) % 3 == 0) {
                sb.append(sep);
            }
            sb.append(digits.charAt(i));
        }
        String prefix = neg ? "-" : "";
        return isEn ? (prefix + sb.toString() + " VND") : (prefix + sb.toString() + " đ");
    }

    public static long extractContractPriceTag(String noteText) {
        if (noteText == null || noteText.isEmpty()) {
            return -1L;
        }
        Matcher m = GIA_HD_TAG_PATTERN.matcher(noteText);
        if (!m.find()) {
            return -1L;
        }
        String digitsOnly = m.group(1).replaceAll("[^0-9]", "");
        if (digitsOnly.isEmpty()) {
            return -1L;
        }
        try {
            return Long.parseLong(digitsOnly);
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    public static String upsertContractPriceTag(String existingNote, long contractPriceVnd) {
        String base = normalizeMultilineNfc(existingNote);
        if (contractPriceVnd < 0L) {
            return base;
        }
        String tag = "[GIA_HD:" + contractPriceVnd + "]";
        Matcher m = GIA_HD_TAG_PATTERN.matcher(base);
        if (m.find()) {
            return m.replaceFirst(tag).trim();
        }
        if (base.isEmpty()) {
            return tag;
        }
        return tag + " " + base;
    }

    public static String sanitizeDriveFolderSegment(String raw) {
        String nfc = normalizeNfc(raw);
        if (nfc.isEmpty()) {
            return "Khach_Hang_Chua_Roi_Ten";
        }
        String safe = nfc.replaceAll("[\\\\/:*?\"<>|]+", "_").replaceAll("\\s+", " ").trim();
        if (safe.length() > 96) {
            safe = safe.substring(0, 96).trim();
        }
        return safe.isEmpty() ? "Khach_Hang" : safe;
    }

    public static String getVoucherTypeLabel(String voucherType, boolean isEn) {
        String code = voucherType == null ? "" : voucherType.trim().toUpperCase(Locale.US);
        if (VOUCHER_SERIAL.equals(code)) {
            return isEn ? "Equipment Serial Stamp Photo" : "Ảnh Tem Serial Thiết bị Y tế";
        }
        if (VOUCHER_PAYMENT.equals(code)) {
            return isEn ? "Bank Transfer / Receipt Voucher" : "Ủy nhiệm chi / Phiếu thu thanh toán";
        }
        if (VOUCHER_CONTRACT.equals(code)) {
            return isEn ? "Signed Contract / Addendum" : "Hợp đồng / Phụ lục đã ký đóng dấu";
        }
        if (VOUCHER_WARRANTY.equals(code)) {
            return isEn ? "Technical Service & Warranty Record" : "Biên bản Kỹ thuật & Bảo hành";
        }
        return isEn ? "Handover & Acceptance Record (BBNT)" : "Biên bản Bàn giao & Nghiệm thu (BBNT)";
    }

    // -------------------------------------------------------------------------
    // Vietnam Tax ID (10/13/12 digits) & Budget Code (DVQHNS 7 digits) Validator
    // -------------------------------------------------------------------------
    public static final class TaxFormatCheck {
        public final boolean valid;
        public final String kind;
        public final String normalizedCode;
        public final String message;

        public TaxFormatCheck(boolean valid, String kind, String normalizedCode, String message) {
            this.valid = valid;
            this.kind = kind == null ? TAX_KIND_INVALID : kind;
            this.normalizedCode = normalizedCode == null ? "" : normalizedCode;
            this.message = message == null ? "" : message;
        }
    }

    public static String normalizeTaxOrDvqhns(String raw) {
        if (raw == null) {
            return "";
        }
        String compact = raw.trim().replaceAll("[\\s.]+", "");
        String digitsOnly = compact.replaceAll("[^0-9]", "");
        if (digitsOnly.length() == 13) {
            return digitsOnly.substring(0, 10) + "-" + digitsOnly.substring(10, 13);
        }
        return digitsOnly;
    }

    private static boolean verifyTenDigitEnterpriseMstChecksum(String tenDigits) {
        if (tenDigits == null || tenDigits.length() != 10) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            char c = tenDigits.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
            sum += (c - '0') * VN_MST_WEIGHTS[i];
        }
        char lastChar = tenDigits.charAt(9);
        if (lastChar < '0' || lastChar > '9') {
            return false;
        }
        int rem = sum % 11;
        int expectedCheckDigit = 10 - rem;
        return expectedCheckDigit < 10 && expectedCheckDigit == (lastChar - '0');
    }

    public static TaxFormatCheck validateVietnamTaxOrDvqhns(String rawInput, boolean isEn) {
        String norm = normalizeTaxOrDvqhns(rawInput);
        if (norm.isEmpty()) {
            return new TaxFormatCheck(
                    false,
                    TAX_KIND_INVALID,
                    "",
                    isEn ? "Please enter a 10/13-digit Tax ID (MST) or 7-digit Hospital Budget Code (DVQHNS)."
                            : "Vui lòng nhập Mã số thuế (10/13 số), MST cá nhân (12 số) hoặc Mã ĐVQHNS (7 số)."
            );
        }

        // 1) 7-digit Ma DVQHNS (don vi su nghiep y te / benh vien cong lap)
        if (norm.length() == 7) {
            char first = norm.charAt(0);
            if (first == '1' || first == '2' || first == '3' || first == '9') {
                return new TaxFormatCheck(
                        true,
                        TAX_KIND_DVQHNS_7,
                        norm,
                        isEn ? "Valid 7-digit State Budget Unit Code (DVQHNS)."
                                : "Mã ĐVQHNS 7 chữ số hợp lệ (Bệnh viện / Đơn vị sự nghiệp công lập)."
                );
            }
            return new TaxFormatCheck(
                    false,
                    TAX_KIND_INVALID,
                    norm,
                    isEn ? "7-digit DVQHNS code usually starts with 1, 2, 3, or 9."
                            : "Mã ĐVQHNS 7 chữ số không đúng đầu số chuẩn (1, 2, 3 hoặc 9)."
            );
        }

        // 2) 10-digit Enterprise MST
        if (norm.length() == 10) {
            if (verifyTenDigitEnterpriseMstChecksum(norm)) {
                return new TaxFormatCheck(
                        true,
                        TAX_KIND_ENTERPRISE_10,
                        norm,
                        isEn ? "Valid 10-digit Vietnam Enterprise Tax ID (Modulo-11 verified)."
                                : "Mã số thuế doanh nghiệp 10 số hợp lệ (khớp số kiểm tra Modulo-11)."
                );
            }
            return new TaxFormatCheck(
                    false,
                    TAX_KIND_INVALID,
                    norm,
                    isEn ? "10-digit Tax ID failed Modulo-11 check digit — please re-check for typos."
                            : "Mã số thuế 10 số sai chữ số kiểm tra cuối (Modulo-11) — vui lòng kiểm tra lại số gõ nhầm."
            );
        }

        // 3) 13-digit Branch MST (XXXXXXXXXX-XXX)
        if (norm.length() == 14 && norm.charAt(10) == '-') {
            String root10 = norm.substring(0, 10);
            String branch3 = norm.substring(11, 14);
            int branchNum = 0;
            try {
                branchNum = Integer.parseInt(branch3);
            } catch (NumberFormatException ignored) {
            }
            if (!verifyTenDigitEnterpriseMstChecksum(root10)) {
                return new TaxFormatCheck(
                        false,
                        TAX_KIND_INVALID,
                        norm,
                        isEn ? "Root 10 digits of 13-digit Branch Tax ID failed Modulo-11 verification."
                                : "10 số đầu của MST chi nhánh 13 số không khớp thuật toán kiểm tra Modulo-11."
                );
            }
            if (branchNum < 1 || branchNum > 999) {
                return new TaxFormatCheck(
                        false,
                        TAX_KIND_INVALID,
                        norm,
                        isEn ? "Branch suffix must be between 001 and 999."
                                : "3 số đuôi chi nhánh phải nằm trong khoảng 001 đến 999."
                );
            }
            return new TaxFormatCheck(
                    true,
                    TAX_KIND_BRANCH_13,
                    norm,
                    isEn ? "Valid 13-digit Branch Tax ID (Modulo-11 verified)."
                            : "Mã số thuế Chi nhánh 13 số hợp lệ (khớp Modulo-11)."
            );
        }

        // 4) 12-digit Personal / Household Business CCCD Tax ID (TT 86/2024/TT-BTC)
        if (norm.length() == 12) {
            int prov = 0;
            try {
                prov = Integer.parseInt(norm.substring(0, 3));
            } catch (NumberFormatException ignored) {
            }
            if (prov >= 1 && prov <= 96) {
                return new TaxFormatCheck(
                        true,
                        TAX_KIND_PERSONAL_12,
                        norm,
                        isEn ? "Valid 12-digit Personal/Household ID Tax Code (Circular 86/2024)."
                                : "Mã số định danh thuế 12 số (Hộ kinh doanh / Bác sĩ cá nhân theo TT 86/2024) hợp lệ."
                );
            }
        }

        return new TaxFormatCheck(
                false,
                TAX_KIND_INVALID,
                norm,
                isEn ? ("Unrecognized Tax ID length (" + norm.replace("-", "").length() + " digits). Expected 10, 13, 12, or 7 digits.")
                        : ("Độ dài mã không hợp lệ (" + norm.replace("-", "").length() + " chữ số). Cần nhập 10 số, 13 số, 12 số CCCD hoặc 7 số ĐVQHNS.")
        );
    }

    // =========================================================================
    // 2. Requests_Queue Item (License Activation / Upgrade / Replace PC)
    // =========================================================================
    public static final class LicenseRequestItem {
        public final String requestId;
        public final String entityCode;
        public final String deviceCode;
        public final String winId;
        public final String mbId;
        public final String pcName;
        public final String customerName;
        public final String taxId;
        public final String customerEmail;
        public final String customerPhone;
        public final String requestedTier;
        public final String currentTier;
        public final String requestType;
        public final String status;
        public final long quotedAmountVnd;
        public final long contractOverrideVnd;
        public final String batchCode;
        public final String oldDeviceCode;
        public final String expiryPolicy;
        public final String createdAt;
        public final String updatedAt;
        public final String internalNote;
        public final String escalationNote;
        public final String escalatedBy;
        public final String issuedTokenPreview;

        public LicenseRequestItem(
                String requestId,
                String entityCode,
                String deviceCode,
                String winId,
                String mbId,
                String pcName,
                String customerName,
                String taxId,
                String customerEmail,
                String customerPhone,
                String requestedTier,
                String currentTier,
                String requestType,
                String status,
                long quotedAmountVnd,
                long contractOverrideVnd,
                String batchCode,
                String oldDeviceCode,
                String expiryPolicy,
                String createdAt,
                String updatedAt,
                String internalNote,
                String escalationNote,
                String escalatedBy,
                String issuedTokenPreview) {
            this.requestId = normalizeNfc(requestId);
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.deviceCode = normalizeDeviceCode(deviceCode);
            this.winId = normalizeNfc(winId).toUpperCase(Locale.US);
            this.mbId = normalizeNfc(mbId).toUpperCase(Locale.US);
            this.pcName = normalizeNfc(pcName);
            this.customerName = normalizeNfc(customerName);
            this.taxId = normalizeTaxOrDvqhns(taxId);
            this.customerEmail = normalizeNfc(customerEmail);
            this.customerPhone = normalizeNfc(customerPhone);
            this.requestedTier = normalizeTier(requestedTier);
            this.currentTier = normalizeNfc(currentTier).toUpperCase(Locale.US);
            this.requestType = normalizeRequestType(requestType);
            this.status = normalizeRequestStatus(status);
            this.quotedAmountVnd = Math.max(0L, quotedAmountVnd);
            long parsedTag = extractContractPriceTag(internalNote);
            this.contractOverrideVnd = contractOverrideVnd >= 0L ? contractOverrideVnd : parsedTag;
            this.batchCode = normalizeNfc(batchCode).toUpperCase(Locale.US);
            this.oldDeviceCode = normalizeDeviceCode(oldDeviceCode);
            String cleanExp = normalizeNfc(expiryPolicy).toUpperCase(Locale.US);
            this.expiryPolicy = cleanExp.isEmpty() ? "PERPETUAL" : cleanExp;
            this.createdAt = normalizeNfc(createdAt);
            this.updatedAt = normalizeNfc(updatedAt);
            this.internalNote = normalizeMultilineNfc(internalNote);
            this.escalationNote = normalizeMultilineNfc(escalationNote);
            this.escalatedBy = normalizeNfc(escalatedBy);
            this.issuedTokenPreview = normalizeNfc(issuedTokenPreview);
        }

        private static String normalizeRequestType(String raw) {
            if (raw == null) {
                return REQ_TYPE_NEW;
            }
            String u = raw.trim().toUpperCase(Locale.US);
            if (u.contains("REPLACE") || u.contains("DOI_PC") || u.contains("SWAP")) {
                return REQ_TYPE_REPLACE_PC;
            }
            if (u.contains("UPGRADE") || u.contains("NANG_CAP")) {
                return REQ_TYPE_UPGRADE;
            }
            if (u.contains("RENEW") || u.contains("GIA_HAN")) {
                return REQ_TYPE_RENEW;
            }
            if (u.contains("BATCH") || u.contains("LO")) {
                return REQ_TYPE_BATCH_SEAT;
            }
            return REQ_TYPE_NEW;
        }

        private static String normalizeRequestStatus(String raw) {
            if (raw == null || raw.trim().isEmpty()) {
                return STATUS_PENDING;
            }
            String u = raw.trim().toUpperCase(Locale.US);
            if (u.contains("ESCALAT") || u.contains("TRINH") || u.contains("WAIT_MANAGER")) {
                return STATUS_ESCALATED_MANAGER;
            }
            if (u.contains("WAIT") || u.contains("PAYMENT") || u.contains("CHO_TT")) {
                return STATUS_WAITING_PAYMENT;
            }
            if (u.contains("APPROV") || u.contains("ACTIVE") || u.contains("ISSUED")) {
                return STATUS_APPROVED;
            }
            if (u.contains("REVOK")) {
                return STATUS_REVOKED_REPLACED;
            }
            if (u.contains("REJECT") || u.contains("CANCEL")) {
                return STATUS_REJECTED;
            }
            return STATUS_PENDING;
        }

        public boolean isActionablePending() {
            return STATUS_PENDING.equals(status)
                    || STATUS_WAITING_PAYMENT.equals(status)
                    || STATUS_ESCALATED_MANAGER.equals(status);
        }

        public boolean isReplacePcFlow() {
            return REQ_TYPE_REPLACE_PC.equals(requestType) || !oldDeviceCode.isEmpty();
        }

        public long getEffectiveAmountVnd() {
            if (contractOverrideVnd >= 0L) {
                return contractOverrideVnd;
            }
            if (quotedAmountVnd > 0L || isReplacePcFlow()) {
                return quotedAmountVnd;
            }
            return getSuggestedKctPriceVnd(requestedTier, expiryPolicy);
        }

        public String getLocalizedStatusBadge(boolean isEn) {
            if (STATUS_ESCALATED_MANAGER.equals(status)) {
                return isEn ? "ESCALATED TO MANAGER" : "ĐÃ TRÌNH QUẢN LÝ";
            }
            if (STATUS_WAITING_PAYMENT.equals(status)) {
                return isEn ? "WAITING PAYMENT" : "CHỜ THANH TOÁN";
            }
            if (STATUS_APPROVED.equals(status)) {
                return isEn ? "ISSUED (ANM4)" : "ĐÃ CẤP KEY ANM4";
            }
            if (STATUS_REVOKED_REPLACED.equals(status)) {
                return isEn ? "REVOKED / SWAPPED" : "ĐÃ THU HỒI ĐỔI PC";
            }
            if (STATUS_REJECTED.equals(status)) {
                return isEn ? "REJECTED" : "TỪ CHỐI";
            }
            return isEn ? "PENDING REVIEW" : "CHỜ XỬ LÝ";
        }

        public String getLocalizedTypeLabel(boolean isEn) {
            if (REQ_TYPE_REPLACE_PC.equals(requestType)) {
                return isEn ? "Warranty PC Swap (0 VND)" : "Đổi PC Bảo hành (0 đ)";
            }
            if (REQ_TYPE_UPGRADE.equals(requestType)) {
                String from = currentTier.isEmpty() ? "BASIC" : currentTier;
                return isEn ? ("Upgrade " + from + " -> " + requestedTier) : ("Nâng cấp " + from + " -> " + requestedTier);
            }
            if (REQ_TYPE_RENEW.equals(requestType)) {
                return isEn ? "Subscription Renewal" : "Gia hạn thuê bao";
            }
            if (REQ_TYPE_BATCH_SEAT.equals(requestType)) {
                return isEn ? ("Batch Seat (" + batchCode + ")") : ("Kích hoạt Lô (" + batchCode + ")");
            }
            return isEn ? "New Activation" : "Cấp mới bản quyền";
        }

        public boolean matchesQuery(String rawQuery) {
            String q = normalizeNfc(rawQuery).toLowerCase(Locale.US);
            if (q.isEmpty()) {
                return true;
            }
            return requestId.toLowerCase(Locale.US).contains(q)
                    || deviceCode.toLowerCase(Locale.US).contains(q)
                    || oldDeviceCode.toLowerCase(Locale.US).contains(q)
                    || customerName.toLowerCase(Locale.US).contains(q)
                    || taxId.toLowerCase(Locale.US).contains(q)
                    || customerPhone.toLowerCase(Locale.US).contains(q)
                    || batchCode.toLowerCase(Locale.US).contains(q)
                    || pcName.toLowerCase(Locale.US).contains(q)
                    || requestedTier.toLowerCase(Locale.US).contains(q);
        }

        public String buildZaloCustomerStatusText(boolean isEn) {
            String corp = LegalInfo.getEntityDisplayName(entityCode);
            if (isEn) {
                return "[" + corp + " — License Desk]\n"
                        + "• Unit: " + customerName + "\n"
                        + "• Device Code: " + deviceCode + "\n"
                        + "• Package: " + getTierDisplayName(requestedTier, true) + " (" + expiryPolicy + ")\n"
                        + "• Status: " + getLocalizedStatusBadge(true) + "\n"
                        + "• Support Hotline: " + LegalInfo.AN_HOTLINE;
            }
            return "[" + corp + " — Thông tin Hồ sơ Bản quyền]\n"
                    + "• Đơn vị: " + customerName + "\n"
                    + "• Mã thiết bị: " + deviceCode + "\n"
                    + "• Gói đăng ký: " + getTierDisplayName(requestedTier, false) + " (" + expiryPolicy + ")\n"
                    + "• Trạng thái: " + getLocalizedStatusBadge(false) + "\n"
                    + "• Hotline Kỹ thuật: " + LegalInfo.AN_HOTLINE;
        }

        public LicenseRequestItem withEscalation(String noteFromStaff, String staffAccount, long customPriceVnd) {
            String mergedInternal = customPriceVnd >= 0L
                    ? upsertContractPriceTag(internalNote, customPriceVnd)
                    : internalNote;
            return new LicenseRequestItem(
                    requestId,
                    entityCode,
                    deviceCode,
                    winId,
                    mbId,
                    pcName,
                    customerName,
                    taxId,
                    customerEmail,
                    customerPhone,
                    requestedTier,
                    currentTier,
                    requestType,
                    STATUS_ESCALATED_MANAGER,
                    quotedAmountVnd,
                    customPriceVnd >= 0L ? customPriceVnd : contractOverrideVnd,
                    batchCode,
                    oldDeviceCode,
                    expiryPolicy,
                    createdAt,
                    createdAt,
                    mergedInternal,
                    noteFromStaff,
                    staffAccount,
                    issuedTokenPreview
            );
        }

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("requestId", requestId);
            o.put("entityCode", entityCode);
            o.put("deviceCode", deviceCode);
            o.put("winId", winId);
            o.put("mbId", mbId);
            o.put("pcName", pcName);
            o.put("customerName", customerName);
            o.put("taxId", taxId);
            o.put("customerEmail", customerEmail);
            o.put("customerPhone", customerPhone);
            o.put("requestedTier", requestedTier);
            o.put("currentTier", currentTier);
            o.put("requestType", requestType);
            o.put("status", status);
            o.put("quotedAmountVnd", quotedAmountVnd);
            o.put("contractOverrideVnd", contractOverrideVnd);
            o.put("batchCode", batchCode);
            o.put("oldDeviceCode", oldDeviceCode);
            o.put("expiryPolicy", expiryPolicy);
            o.put("createdAt", createdAt);
            o.put("updatedAt", updatedAt);
            o.put("internalNote", internalNote);
            o.put("escalationNote", escalationNote);
            o.put("escalatedBy", escalatedBy);
            o.put("issuedTokenPreview", issuedTokenPreview);
            return o;
        }

        public static LicenseRequestItem fromJson(JSONObject src) {
            if (src == null) {
                return null;
            }
            return new LicenseRequestItem(
                    src.optString("requestId", src.optString("id", "")),
                    src.optString("entityCode", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    src.optString("deviceCode", ""),
                    src.optString("winId", ""),
                    src.optString("mbId", ""),
                    src.optString("pcName", ""),
                    src.optString("customerName", src.optString("customer", "")),
                    src.optString("taxId", ""),
                    src.optString("customerEmail", src.optString("email", "")),
                    src.optString("customerPhone", src.optString("phone", "")),
                    src.optString("requestedTier", src.optString("tier", TIER_BASIC)),
                    src.optString("currentTier", ""),
                    src.optString("requestType", REQ_TYPE_NEW),
                    src.optString("status", STATUS_PENDING),
                    src.optLong("quotedAmountVnd", src.optLong("amountVnd", 0L)),
                    src.optLong("contractOverrideVnd", -1L),
                    src.optString("batchCode", ""),
                    src.optString("oldDeviceCode", ""),
                    src.optString("expiryPolicy", "PERPETUAL"),
                    src.optString("createdAt", ""),
                    src.optString("updatedAt", ""),
                    src.optString("internalNote", src.optString("note", "")),
                    src.optString("escalationNote", ""),
                    src.optString("escalatedBy", ""),
                    src.optString("issuedTokenPreview", "")
            );
        }
    }

    // =========================================================================
    // 3. Trial_Registry Item (30-Day Clinical Software Trials)
    // =========================================================================
    public static final class TrialRegistryItem {
        public final String trialId;
        public final String entityCode;
        public final String deviceCode;
        public final String customerName;
        public final String contactPhone;
        public final String tier;
        public final String startedAt;
        public final String expiresAt;
        public final int daysRemaining;
        public final int trialCount;
        public final String status;
        public final String note;

        public TrialRegistryItem(
                String trialId,
                String entityCode,
                String deviceCode,
                String customerName,
                String contactPhone,
                String tier,
                String startedAt,
                String expiresAt,
                int daysRemaining,
                int trialCount,
                String status,
                String note) {
            this.trialId = normalizeNfc(trialId);
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.deviceCode = normalizeDeviceCode(deviceCode);
            this.customerName = normalizeNfc(customerName);
            this.contactPhone = normalizeNfc(contactPhone);
            this.tier = normalizeTier(tier);
            this.startedAt = normalizeNfc(startedAt);
            this.expiresAt = normalizeNfc(expiresAt);
            this.daysRemaining = daysRemaining;
            this.trialCount = Math.max(1, trialCount);
            this.status = normalizeNfc(status).toUpperCase(Locale.US);
            this.note = normalizeMultilineNfc(note);
        }

        public boolean isExpiringSoonOrExpired() {
            return daysRemaining <= 7 || "EXPIRED".equals(status) || "EXPIRING_SOON".equals(status);
        }

        public String getStatusBadge(boolean isEn) {
            if ("CONVERTED".equals(status)) {
                return isEn ? "CONVERTED TO PAID" : "ĐÃ LÊN BẢN THƯƠNG MẠI";
            }
            if (daysRemaining < 0 || "EXPIRED".equals(status)) {
                return isEn ? "TRIAL EXPIRED" : "HẾT HẠN DÙNG THỬ";
            }
            if (daysRemaining <= 5) {
                return isEn ? ("EXPIRING IN " + daysRemaining + "D") : ("SẮP HẾT HẠN (" + daysRemaining + " NGÀY)");
            }
            return isEn ? ("TRIAL · " + daysRemaining + "D LEFT") : ("ĐANG DÙNG THỬ · CÒN " + daysRemaining + " NGÀY");
        }

        public boolean matchesQuery(String rawQuery) {
            String q = normalizeNfc(rawQuery).toLowerCase(Locale.US);
            if (q.isEmpty()) {
                return true;
            }
            return trialId.toLowerCase(Locale.US).contains(q)
                    || deviceCode.toLowerCase(Locale.US).contains(q)
                    || customerName.toLowerCase(Locale.US).contains(q)
                    || contactPhone.toLowerCase(Locale.US).contains(q);
        }

        public static TrialRegistryItem fromJson(JSONObject src) {
            if (src == null) {
                return null;
            }
            return new TrialRegistryItem(
                    src.optString("trialId", ""),
                    src.optString("entityCode", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    src.optString("deviceCode", ""),
                    src.optString("customerName", ""),
                    src.optString("contactPhone", ""),
                    src.optString("tier", TIER_PRO1),
                    src.optString("startedAt", ""),
                    src.optString("expiresAt", ""),
                    src.optInt("daysRemaining", 0),
                    src.optInt("trialCount", 1),
                    src.optString("status", "ACTIVE"),
                    src.optString("note", "")
            );
        }
    }

    // =========================================================================
    // 4. Batch_Contracts Item (Multi-Seat Hospital / Chain License Contracts)
    // =========================================================================
    public static final class BatchContractItem {
        public final String batchCode;
        public final String contractNo;
        public final String entityCode;
        public final String customerName;
        public final String taxId;
        public final String tier;
        public final String expiryPolicy;
        public final int totalSeats;
        public final int activatedSeats;
        public final int pendingPinSeats;
        public final String validUntil;
        public final String status;
        public final String activatedDevicesCsv;
        public final String note;

        public BatchContractItem(
                String batchCode,
                String contractNo,
                String entityCode,
                String customerName,
                String taxId,
                String tier,
                String expiryPolicy,
                int totalSeats,
                int activatedSeats,
                int pendingPinSeats,
                String validUntil,
                String status,
                String activatedDevicesCsv,
                String note) {
            this.batchCode = normalizeNfc(batchCode).toUpperCase(Locale.US);
            this.contractNo = normalizeNfc(contractNo);
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.customerName = normalizeNfc(customerName);
            this.taxId = normalizeTaxOrDvqhns(taxId);
            this.tier = normalizeTier(tier);
            String cleanExp = normalizeNfc(expiryPolicy).toUpperCase(Locale.US);
            this.expiryPolicy = cleanExp.isEmpty() ? "PERPETUAL" : cleanExp;
            this.totalSeats = Math.max(0, totalSeats);
            this.activatedSeats = Math.max(0, activatedSeats);
            this.pendingPinSeats = Math.max(0, pendingPinSeats);
            this.validUntil = normalizeNfc(validUntil);
            String st = normalizeNfc(status).toUpperCase(Locale.US);
            this.status = st.isEmpty() ? "ACTIVE" : st;
            this.activatedDevicesCsv = normalizeNfc(activatedDevicesCsv);
            this.note = normalizeMultilineNfc(note);
        }

        public int getRemainingSeats() {
            return Math.max(0, totalSeats - activatedSeats);
        }

        public String getSeatQuotaSummary(boolean isEn) {
            int rem = getRemainingSeats();
            if (isEn) {
                return "Used " + activatedSeats + "/" + totalSeats + " seats  ·  Remaining: " + rem
                        + (pendingPinSeats > 0 ? (" (+" + pendingPinSeats + " waiting PIN)") : "");
            }
            return "Đã cấp " + activatedSeats + "/" + totalSeats + " máy  ·  Còn lại: " + rem + " suất"
                    + (pendingPinSeats > 0 ? (" (+" + pendingPinSeats + " chờ duyệt PIN)") : "");
        }

        public boolean matchesQuery(String rawQuery) {
            String q = normalizeNfc(rawQuery).toLowerCase(Locale.US);
            if (q.isEmpty()) {
                return true;
            }
            return batchCode.toLowerCase(Locale.US).contains(q)
                    || contractNo.toLowerCase(Locale.US).contains(q)
                    || customerName.toLowerCase(Locale.US).contains(q)
                    || taxId.toLowerCase(Locale.US).contains(q)
                    || activatedDevicesCsv.toLowerCase(Locale.US).contains(q);
        }

        public static BatchContractItem fromJson(JSONObject src) {
            if (src == null) {
                return null;
            }
            return new BatchContractItem(
                    src.optString("batchCode", ""),
                    src.optString("contractNo", ""),
                    src.optString("entityCode", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    src.optString("customerName", ""),
                    src.optString("taxId", ""),
                    src.optString("tier", TIER_PRO2),
                    src.optString("expiryPolicy", "PERPETUAL"),
                    src.optInt("totalSeats", 0),
                    src.optInt("activatedSeats", 0),
                    src.optInt("pendingPinSeats", 0),
                    src.optString("validUntil", ""),
                    src.optString("status", "ACTIVE"),
                    src.optString("activatedDevicesCsv", ""),
                    src.optString("note", "")
            );
        }
    }

    // =========================================================================
    // 5. EquipmentWarrantyItem (Serial Medical Device & 12/24M Warranty Ledger)
    // =========================================================================
    public static final class EquipmentWarrantyItem {
        public final String warrantyId;
        public final String entityCode;
        public final String serialNumber;
        public final String equipmentName;
        public final String modelName;
        public final String brandName;
        public final String customerName;
        public final String customerPhone;
        public final String contractNo;
        public final String handoverDate;
        public final int warrantyMonths;
        public final String warrantyExpiryDate;
        public final int daysRemaining;
        public final String status;
        public final String driveFolderPath;
        public final String note;

        public EquipmentWarrantyItem(
                String warrantyId,
                String entityCode,
                String serialNumber,
                String equipmentName,
                String modelName,
                String brandName,
                String customerName,
                String customerPhone,
                String contractNo,
                String handoverDate,
                int warrantyMonths,
                String warrantyExpiryDate,
                int daysRemaining,
                String status,
                String driveFolderPath,
                String note) {
            this.warrantyId = normalizeNfc(warrantyId);
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.serialNumber = normalizeNfc(serialNumber).toUpperCase(Locale.US);
            this.equipmentName = normalizeNfc(equipmentName);
            this.modelName = normalizeNfc(modelName);
            this.brandName = normalizeNfc(brandName);
            this.customerName = normalizeNfc(customerName);
            this.customerPhone = normalizeNfc(customerPhone);
            this.contractNo = normalizeNfc(contractNo);
            this.handoverDate = normalizeNfc(handoverDate);
            this.warrantyMonths = warrantyMonths <= 0 ? 12 : warrantyMonths;
            this.warrantyExpiryDate = normalizeNfc(warrantyExpiryDate);
            this.daysRemaining = daysRemaining;
            String st = normalizeNfc(status).toUpperCase(Locale.US);
            this.status = st.isEmpty() ? "IN_WARRANTY" : st;
            this.driveFolderPath = normalizeNfc(driveFolderPath);
            this.note = normalizeMultilineNfc(note);
        }

        public String getStatusBadge(boolean isEn) {
            if ("UNDER_REPAIR".equals(status)) {
                return isEn ? "IN SERVICE / REPAIR" : "ĐANG XỬ LÝ KỸ THUẬT";
            }
            if (daysRemaining < 0 || "EXPIRED".equals(status)) {
                return isEn ? "OUT OF WARRANTY" : "HẾT HẠN BẢO HÀNH";
            }
            if (daysRemaining <= 30 || "EXPIRING_SOON".equals(status)) {
                return isEn ? ("WARRANTY ENDS IN " + daysRemaining + "D")
                        : ("SẮP HẾT BH (" + daysRemaining + " NGÀY)");
            }
            return isEn ? ("IN WARRANTY (" + warrantyMonths + "M)")
                    : ("CÒN BẢO HÀNH (" + warrantyMonths + "T)");
        }

        public boolean matchesQuery(String rawQuery) {
            String q = normalizeNfc(rawQuery).toLowerCase(Locale.US);
            if (q.isEmpty()) {
                return true;
            }
            return serialNumber.toLowerCase(Locale.US).contains(q)
                    || equipmentName.toLowerCase(Locale.US).contains(q)
                    || modelName.toLowerCase(Locale.US).contains(q)
                    || brandName.toLowerCase(Locale.US).contains(q)
                    || customerName.toLowerCase(Locale.US).contains(q)
                    || customerPhone.toLowerCase(Locale.US).contains(q)
                    || contractNo.toLowerCase(Locale.US).contains(q);
        }

        public String buildZaloWarrantySummary(boolean isEn) {
            String corp = LegalInfo.getEntityDisplayName(entityCode);
            if (isEn) {
                return "[" + corp + " — Equipment Warranty Check]\n"
                        + "• Device: " + equipmentName + " (" + modelName + ")\n"
                        + "• Serial No: " + serialNumber + "\n"
                        + "• Customer: " + customerName + " | Contract: " + contractNo + "\n"
                        + "• Handover: " + handoverDate + " -> Expiry: " + warrantyExpiryDate + " (" + getStatusBadge(true) + ")";
            }
            return "[" + corp + " — Tra cứu Bảo hành Thiết bị Y tế]\n"
                    + "• Thiết bị: " + equipmentName + " (" + modelName + ")\n"
                    + "• Số Serial: " + serialNumber + "\n"
                    + "• Đơn vị: " + customerName + " | HĐ: " + contractNo + "\n"
                    + "• Bàn giao: " + handoverDate + " -> Hạn BH: " + warrantyExpiryDate + " (" + getStatusBadge(false) + ")";
        }

        public static EquipmentWarrantyItem fromJson(JSONObject src) {
            if (src == null) {
                return null;
            }
            return new EquipmentWarrantyItem(
                    src.optString("warrantyId", ""),
                    src.optString("entityCode", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    src.optString("serialNumber", src.optString("serial", "")),
                    src.optString("equipmentName", ""),
                    src.optString("modelName", ""),
                    src.optString("brandName", ""),
                    src.optString("customerName", ""),
                    src.optString("customerPhone", ""),
                    src.optString("contractNo", ""),
                    src.optString("handoverDate", ""),
                    src.optInt("warrantyMonths", 12),
                    src.optString("warrantyExpiryDate", ""),
                    src.optInt("daysRemaining", 0),
                    src.optString("status", "IN_WARRANTY"),
                    src.optString("driveFolderPath", ""),
                    src.optString("note", "")
            );
        }
    }

    // =========================================================================
    // 6. TaxLookupResult, CsTechWorkspaceSnapshot & Drive Voucher Envelopes
    // =========================================================================
    public static final class TaxLookupResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean validFormat;
        public final String codeKind;
        public final String normalizedTaxId;
        public final String companyNameUpper;
        public final String registeredAddress;
        public final String representative;
        public final String taxStatus;
        public final String sourceLabel;
        public final String message;

        public TaxLookupResult(
                boolean ok,
                boolean sessionRevoked,
                boolean validFormat,
                String codeKind,
                String normalizedTaxId,
                String companyNameUpper,
                String registeredAddress,
                String representative,
                String taxStatus,
                String sourceLabel,
                String message) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.validFormat = validFormat;
            this.codeKind = normalizeNfc(codeKind);
            this.normalizedTaxId = normalizeTaxOrDvqhns(normalizedTaxId);
            this.companyNameUpper = normalizeNfc(companyNameUpper).toUpperCase(Locale.getDefault());
            this.registeredAddress = normalizeNfc(registeredAddress);
            this.representative = normalizeNfc(representative);
            this.taxStatus = normalizeNfc(taxStatus);
            this.sourceLabel = normalizeNfc(sourceLabel);
            this.message = normalizeMultilineNfc(message);
        }

        public String buildFormattedBillingBlock() {
            StringBuilder sb = new StringBuilder();
            if (!companyNameUpper.isEmpty()) {
                sb.append(companyNameUpper).append("\n");
            }
            sb.append("MST / ĐVQHNS: ").append(normalizedTaxId);
            if (!registeredAddress.isEmpty()) {
                sb.append("\nĐịa chỉ: ").append(registeredAddress);
            }
            if (!representative.isEmpty()) {
                sb.append("\nĐại diện: ").append(representative);
            }
            return sb.toString();
        }
    }

    public static final class CsTechWorkspaceSnapshot {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean offlineDemoData;
        public final String entityCode;
        public final String fetchedAtHm;
        public final long fetchedEpochMs;
        public final String message;

        public final int pendingQueueCount;
        public final int waitingPaymentCount;
        public final int escalatedManagerCount;
        public final int replacePcCount;
        public final int expiringTrialsCount;
        public final int activeBatchCount;
        public final int totalRemainingBatchSeats;
        public final int warrantiesCount;

        public final List<LicenseRequestItem> requests;
        public final List<TrialRegistryItem> trials;
        public final List<BatchContractItem> batches;
        public final List<EquipmentWarrantyItem> warranties;

        public CsTechWorkspaceSnapshot(
                boolean ok,
                boolean sessionRevoked,
                boolean offlineDemoData,
                String entityCode,
                String fetchedAtHm,
                long fetchedEpochMs,
                String message,
                List<LicenseRequestItem> requests,
                List<TrialRegistryItem> trials,
                List<BatchContractItem> batches,
                List<EquipmentWarrantyItem> warranties) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.offlineDemoData = offlineDemoData;
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.fetchedAtHm = normalizeNfc(fetchedAtHm);
            this.fetchedEpochMs = fetchedEpochMs;
            this.message = normalizeMultilineNfc(message);

            List<LicenseRequestItem> rList = requests == null
                    ? Collections.<LicenseRequestItem>emptyList()
                    : Collections.unmodifiableList(new ArrayList<LicenseRequestItem>(requests));
            List<TrialRegistryItem> tList = trials == null
                    ? Collections.<TrialRegistryItem>emptyList()
                    : Collections.unmodifiableList(new ArrayList<TrialRegistryItem>(trials));
            List<BatchContractItem> bList = batches == null
                    ? Collections.<BatchContractItem>emptyList()
                    : Collections.unmodifiableList(new ArrayList<BatchContractItem>(batches));
            List<EquipmentWarrantyItem> wList = warranties == null
                    ? Collections.<EquipmentWarrantyItem>emptyList()
                    : Collections.unmodifiableList(new ArrayList<EquipmentWarrantyItem>(warranties));

            this.requests = rList;
            this.trials = tList;
            this.batches = bList;
            this.warranties = wList;

            int pending = 0;
            int waitPay = 0;
            int escalated = 0;
            int replacePc = 0;
            for (LicenseRequestItem item : rList) {
                if (STATUS_PENDING.equals(item.status)) {
                    pending++;
                } else if (STATUS_WAITING_PAYMENT.equals(item.status)) {
                    waitPay++;
                } else if (STATUS_ESCALATED_MANAGER.equals(item.status)) {
                    escalated++;
                }
                if (item.isReplacePcFlow() && item.isActionablePending()) {
                    replacePc++;
                }
            }

            int expTrials = 0;
            for (TrialRegistryItem tr : tList) {
                if (tr.isExpiringSoonOrExpired()) {
                    expTrials++;
                }
            }

            int actBatches = 0;
            int remSeats = 0;
            for (BatchContractItem bc : bList) {
                if (bc.getRemainingSeats() > 0 && "ACTIVE".equalsIgnoreCase(bc.status)) {
                    actBatches++;
                    remSeats += bc.getRemainingSeats();
                }
            }

            this.pendingQueueCount = pending;
            this.waitingPaymentCount = waitPay;
            this.escalatedManagerCount = escalated;
            this.replacePcCount = replacePc;
            this.expiringTrialsCount = expTrials;
            this.activeBatchCount = actBatches;
            this.totalRemainingBatchSeats = remSeats;
            this.warrantiesCount = wList.size();
        }

        public int getTotalOpenQueueCount() {
            return pendingQueueCount + waitingPaymentCount + escalatedManagerCount;
        }
    }

    public static final class TicketActionResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean offlineDemoData;
        public final String requestId;
        public final String newStatus;
        public final String message;
        public final LicenseRequestItem updatedItem;

        public TicketActionResult(
                boolean ok,
                boolean sessionRevoked,
                boolean offlineDemoData,
                String requestId,
                String newStatus,
                String message,
                LicenseRequestItem updatedItem) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.offlineDemoData = offlineDemoData;
            this.requestId = normalizeNfc(requestId);
            this.newStatus = normalizeNfc(newStatus);
            this.message = normalizeMultilineNfc(message);
            this.updatedItem = updatedItem;
        }
    }

    public static final class DriveVoucherUploadRequest {
        public final String entityCode;
        public final String fiscalYear;
        public final String customerName;
        public final String customerTaxId;
        public final String voucherType;
        public final String relatedCode;
        public final String fileName;
        public final String mimeType;
        public final String fileBase64;
        public final long rawSizeBytes;
        public final String note;

        public DriveVoucherUploadRequest(
                String entityCode,
                String fiscalYear,
                String customerName,
                String customerTaxId,
                String voucherType,
                String relatedCode,
                String fileName,
                String mimeType,
                String fileBase64,
                long rawSizeBytes,
                String note) {
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            String yr = normalizeNfc(fiscalYear).replaceAll("[^0-9]", "");
            this.fiscalYear = yr.length() == 4 ? yr : "2026";
            this.customerName = normalizeNfc(customerName);
            this.customerTaxId = normalizeTaxOrDvqhns(customerTaxId);
            String vt = normalizeNfc(voucherType).toUpperCase(Locale.US);
            this.voucherType = vt.isEmpty() ? VOUCHER_BBNT : vt;
            this.relatedCode = normalizeNfc(relatedCode);
            this.fileName = sanitizeDriveFolderSegment(fileName).replace(' ', '_');
            String mt = normalizeNfc(mimeType);
            this.mimeType = mt.isEmpty() ? "image/jpeg" : mt;
            this.fileBase64 = fileBase64 == null ? "" : fileBase64.trim();
            this.rawSizeBytes = Math.max(0L, rawSizeBytes);
            this.note = normalizeMultilineNfc(note);
        }

        public String buildTargetDriveTreePreview() {
            String entityFolder = LegalInfo.ENTITY_CODE_NAM_THANH.equals(entityCode)
                    ? "NAM_THANH_0318438162"
                    : "AN_NGUYEN_0317818605";
            String custRaw = customerTaxId.isEmpty()
                    ? customerName
                    : (customerTaxId + "_" + customerName);
            String custFolder = sanitizeDriveFolderSegment(custRaw);
            return entityFolder + " / " + fiscalYear + " / " + custFolder;
        }
    }

    public static final class DriveVoucherUploadResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean offlineDemoData;
        public final String driveFileId;
        public final String driveFolderPath;
        public final String webViewLink;
        public final long uploadedBytes;
        public final String message;

        public DriveVoucherUploadResult(
                boolean ok,
                boolean sessionRevoked,
                boolean offlineDemoData,
                String driveFileId,
                String driveFolderPath,
                String webViewLink,
                long uploadedBytes,
                String message) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.offlineDemoData = offlineDemoData;
            this.driveFileId = normalizeNfc(driveFileId);
            this.driveFolderPath = normalizeNfc(driveFolderPath);
            this.webViewLink = normalizeNfc(webViewLink);
            this.uploadedBytes = Math.max(0L, uploadedBytes);
            this.message = normalizeMultilineNfc(message);
        }
    }

    // Helper parsers for JSON arrays returned by Code.gs
    public static List<LicenseRequestItem> parseLicenseRequestsArray(JSONArray arr) {
        List<LicenseRequestItem> list = new ArrayList<LicenseRequestItem>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            LicenseRequestItem item = LicenseRequestItem.fromJson(obj);
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }

    public static List<TrialRegistryItem> parseTrialRegistryArray(JSONArray arr) {
        List<TrialRegistryItem> list = new ArrayList<TrialRegistryItem>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            TrialRegistryItem item = TrialRegistryItem.fromJson(obj);
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }

    public static List<BatchContractItem> parseBatchContractsArray(JSONArray arr) {
        List<BatchContractItem> list = new ArrayList<BatchContractItem>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            BatchContractItem item = BatchContractItem.fromJson(obj);
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }

    public static List<EquipmentWarrantyItem> parseEquipmentWarrantiesArray(JSONArray arr) {
        List<EquipmentWarrantyItem> list = new ArrayList<EquipmentWarrantyItem>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            EquipmentWarrantyItem item = EquipmentWarrantyItem.fromJson(obj);
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }
}
