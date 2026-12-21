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
 * Mo hinh Du lieu Nghiep vu Toan He thong An Nguyen Staff Mobile (Giai doan 3.1 & 3.2 - v1.2.0):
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
    public static final String STATUS_REVOKED = "REVOKED";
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

    // Trang thai doi soat So Bao Co Ngan hang (Bank_Transactions: ACB 359061018 / MB 363155969 & 359061018)
    public static final String BANK_MATCH_AUTO = "AUTO_MATCHED";
    public static final String BANK_MATCH_WAIT_PIN = "MATCHED_WAIT_PIN";
    public static final String BANK_MATCH_PARTIAL = "PARTIAL_AMOUNT";
    public static final String BANK_MATCH_UNMATCHED = "UNMATCHED_SYNTAX";
    public static final String BANK_MATCH_MANUAL = "MANUAL_MATCHED";
    public static final String BANK_MATCH_IGNORED = "IGNORED_NON_SALES";

    // Trang thai Hoa don Nhap 50 cot KCT (Einvoice_Drafts -> einvoice.com.vn Thai Son)
    public static final String EINV_DRAFT_LOCAL = "DRAFT_LOCAL";
    public static final String EINV_READY_EXCEL = "READY_EXCEL_IMPORT";
    public static final String EINV_WEB_SAVED = "WEB_DRAFT_SAVED";
    public static final String EINV_PUSHED_WS = "PUSHED_EINVOICE";
    public static final String EINV_EXPORTED_DONE = "EXPORTED_DONE";
    public static final String EINV_CANCELLED = "CANCELLED";

    // Trang thai Cong no Hop dong (Contract_Dossiers)
    public static final String DEBT_ON_SCHEDULE = "ON_SCHEDULE";
    public static final String DEBT_DUE_SOON = "DUE_SOON";
    public static final String DEBT_OVERDUE = "OVERDUE";
    public static final String DEBT_SETTLED = "SETTLED";

    // Tac vu Ky duyet Tu xa bang Ma PIN ANM4 cua Quan ly / Ban Giam doc (Giai doan 3.3)
    public static final String MGR_ACTION_ISSUE_ANM4 = "ISSUE_ANM4";
    public static final String MGR_ACTION_REPLACE_PC = "REPLACE_PC";
    public static final String MGR_ACTION_REVOKE_KEY = "REVOKE_KEY";
    public static final String MGR_ACTION_REJECT = "REJECT_TICKET";

    // Muc do uu tien & Dich dieu huong cua Hop viec To-Do Inbox dau trang (Giai doan 3.1)
    public static final String TODO_SEV_URGENT = "URGENT";
    public static final String TODO_SEV_ACTION = "ACTION";
    public static final String TODO_SEV_INFO = "INFO";

    public static final String TODO_TARGET_CSTECH_PENDING = "CSTECH_PENDING";
    public static final String TODO_TARGET_CSTECH_ESCALATED = "CSTECH_ESCALATED";
    public static final String TODO_TARGET_CSTECH_REPLACE_PC = "CSTECH_REPLACE_PC";
    public static final String TODO_TARGET_CSTECH_TRIALS = "CSTECH_TRIALS";
    public static final String TODO_TARGET_CSTECH_WARRANTIES = "CSTECH_WARRANTIES";
    public static final String TODO_TARGET_DRIVE_MISSING_BBNT = "DRIVE_MISSING_BBNT";
    public static final String TODO_TARGET_ACC_UNMATCHED_BANK = "ACC_UNMATCHED_BANK";
    public static final String TODO_TARGET_ACC_EINVOICE_PUSH = "ACC_EINVOICE_PUSH";
    public static final String TODO_TARGET_ACC_TAX_LEDGER = "ACC_TAX_LEDGER";
    public static final String TODO_TARGET_ACC_RECEIVABLES = "ACC_RECEIVABLES";
    public static final String TODO_TARGET_MGR_ESCALATED_SIGN = "MGR_ESCALATED_SIGN";
    public static final String TODO_TARGET_MGR_REPLACE_PC_SIGN = "MGR_REPLACE_PC_SIGN";
    public static final String TODO_TARGET_MGR_OPEN_SIGN = "MGR_OPEN_SIGN";
    public static final String TODO_TARGET_PORTAL_WORD_A4 = "PORTAL_WORD_A4";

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

    public static String formatCompactVnd(long amountVnd, boolean isEn) {
        long abs = Math.abs(amountVnd);
        String sign = amountVnd < 0L ? "-" : "";
        if (abs >= 1000000000L) {
            double billions = abs / 1000000000.0;
            String num = String.format(isEn ? Locale.US : Locale.GERMANY, "%.2f", billions);
            return sign + num + (isEn ? "B VND" : " tỷ");
        }
        if (abs >= 1000000L) {
            double millions = abs / 1000000.0;
            String fmt = (abs % 1000000L == 0L) ? "%.0f" : "%.1f";
            String num = String.format(isEn ? Locale.US : Locale.GERMANY, fmt, millions);
            return sign + num + (isEn ? "M VND" : " tr");
        }
        return formatVnd(amountVnd, isEn);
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
                return u.contains("REPLACED") ? STATUS_REVOKED_REPLACED : STATUS_REVOKED;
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
            if (STATUS_REVOKED.equals(status)) {
                return isEn ? "REVOKED KEY" : "ĐÃ THU HỒI KEY";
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

        public String buildZaloIssuedLicenseDeliveryText(String tokenOrPreview, boolean isEn) {
            String corp = LegalInfo.getEntityDisplayName(entityCode);
            String tok = (tokenOrPreview == null || tokenOrPreview.trim().isEmpty())
                    ? issuedTokenPreview : tokenOrPreview.trim();
            if (isEn) {
                return "✅ AN NGUYEN DIGITAL VISUAL ACUITY LICENSE ISSUED\n"
                        + "• Provider: " + corp + "\n"
                        + "• Customer: " + customerName + "\n"
                        + "• Target Device: " + deviceCode
                        + (oldDeviceCode.isEmpty() ? "" : (" (Replaces revoked PC " + oldDeviceCode + ")")) + "\n"
                        + "• Package & Term: " + getTierDisplayName(requestedTier, true) + " (" + expiryPolicy + ")\n"
                        + (tok.isEmpty() ? "" : ("• ANM4 Activation Key:\n" + tok + "\n"))
                        + "• Support Hotline: " + LegalInfo.AN_HOTLINE;
            }
            return "✅ THÔNG BÁO CẤP BẢN QUYỀN PHẦN MỀM BẢNG THỊ LỰC SỐ\n"
                    + "• Đơn vị cấp phép: " + corp + "\n"
                    + "• Quý Đơn vị: " + customerName + "\n"
                    + "• Mã thiết bị kích hoạt: " + deviceCode
                    + (oldDeviceCode.isEmpty() ? "" : (" (Cấp đổi thay thế máy cũ đã thu hồi " + oldDeviceCode + ")")) + "\n"
                    + "• Gói & Thời hạn: " + getTierDisplayName(requestedTier, false) + " (" + expiryPolicy + ")\n"
                    + (tok.isEmpty() ? "" : ("• Mã kích hoạt ANM4 (Dán vào Bước 2 trên phần mềm):\n" + tok + "\n"))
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
        public final int remainingMin;
        public final String pcName;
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
            this(trialId, entityCode, deviceCode, customerName, contactPhone, tier,
                    startedAt, expiresAt, daysRemaining, -1, "", trialCount, status, note);
        }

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
                int remainingMin,
                String pcName,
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
            this.remainingMin = remainingMin;
            this.pcName = normalizeNfc(pcName);
            this.trialCount = Math.max(1, trialCount);
            this.status = normalizeNfc(status).toUpperCase(Locale.US);
            this.note = normalizeMultilineNfc(note);
        }

        public boolean isExpiringSoonOrExpired() {
            if ("EXPIRED".equals(status) || "EXPIRING_SOON".equals(status)) {
                return true;
            }
            if (remainingMin >= 0) {
                return remainingMin <= 45;
            }
            return daysRemaining <= 7;
        }

        public String getStatusBadge(boolean isEn) {
            if ("CONVERTED".equals(status)) {
                return isEn ? "CONVERTED TO PAID" : "ĐÃ LÊN BẢN THƯƠNG MẠI";
            }
            if ("EXPIRED".equals(status) || (remainingMin == 0) || (remainingMin < 0 && daysRemaining < 0)) {
                if (remainingMin >= 0 || daysRemaining <= 0) {
                    return isEn ? "03H TRIAL EXPIRED" : "HẾT 03 GIỜ DÙNG THỬ";
                }
                return isEn ? "TRIAL EXPIRED" : "HẾT HẠN DÙNG THỬ";
            }
            if (remainingMin > 0) {
                return isEn ? ("03H TRIAL · " + remainingMin + "M LEFT")
                        : ("DÙNG THỬ 03H · CÒN " + remainingMin + "P");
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
                    || pcName.toLowerCase(Locale.US).contains(q)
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
                    src.optString("contactPhone", src.optString("email", "")),
                    src.optString("tier", TIER_PRO2),
                    src.optString("startedAt", ""),
                    src.optString("expiresAt", ""),
                    src.optInt("daysRemaining", 0),
                    src.optInt("remainingMin", -1),
                    src.optString("pcName", ""),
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
        public final int approvedCount;
        public final int revokedCount;
        public final int rejectedCount;
        public final int expiringTrialsCount;
        public final int activeBatchCount;
        public final int totalUsedBatchSeats;
        public final int totalMaxBatchSeats;
        public final int totalRemainingBatchSeats;
        public final String batchSeatsSummary;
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
            int approved = 0;
            int revoked = 0;
            int rejected = 0;
            for (LicenseRequestItem item : rList) {
                if (STATUS_PENDING.equals(item.status)) {
                    pending++;
                } else if (STATUS_WAITING_PAYMENT.equals(item.status)) {
                    waitPay++;
                } else if (STATUS_ESCALATED_MANAGER.equals(item.status)) {
                    escalated++;
                } else if (STATUS_APPROVED.equals(item.status)) {
                    approved++;
                } else if (STATUS_REVOKED.equals(item.status) || STATUS_REVOKED_REPLACED.equals(item.status)) {
                    revoked++;
                } else if (STATUS_REJECTED.equals(item.status)) {
                    rejected++;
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
            int usedSeats = 0;
            int maxSeats = 0;
            int remSeats = 0;
            for (BatchContractItem bc : bList) {
                if (!"CLOSED".equalsIgnoreCase(bc.status)) {
                    usedSeats += bc.activatedSeats;
                    maxSeats += bc.totalSeats;
                }
                if (bc.getRemainingSeats() > 0 && "ACTIVE".equalsIgnoreCase(bc.status)) {
                    actBatches++;
                    remSeats += bc.getRemainingSeats();
                }
            }

            this.pendingQueueCount = pending;
            this.waitingPaymentCount = waitPay;
            this.escalatedManagerCount = escalated;
            this.replacePcCount = replacePc;
            this.approvedCount = approved;
            this.revokedCount = revoked;
            this.rejectedCount = rejected;
            this.expiringTrialsCount = expTrials;
            this.activeBatchCount = actBatches;
            this.totalUsedBatchSeats = usedSeats;
            this.totalMaxBatchSeats = maxSeats;
            this.totalRemainingBatchSeats = remSeats;
            this.batchSeatsSummary = usedSeats + "/" + maxSeats;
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

    // =========================================================================
    // Stage 3.1 & 3.2 Models: Accounting, Bank_Transactions, Tax_Ledger_KCT,
    // Einvoice_Drafts (50-col KCT), Receivables, Dual-Entity & To-Do Inbox
    // =========================================================================

    public static final class BankTransactionItem {
        public final String txId;
        public final String entityCode;
        public final String bankName;
        public final String accountNumber;
        public final long amountVnd;
        public final String transferContent;
        public final String senderName;
        public final String txTimestamp;
        public final String matchStatus;
        public final String matchedRequestId;
        public final String matchedDeviceCode;
        public final String issuedTier;
        public final long requiredAmountVnd;
        public final String sourceChannel;
        public final String note;

        public BankTransactionItem(
                String txId,
                String entityCode,
                String bankName,
                String accountNumber,
                long amountVnd,
                String transferContent,
                String senderName,
                String txTimestamp,
                String matchStatus,
                String matchedRequestId,
                String matchedDeviceCode,
                String sourceChannel,
                String note) {
            this(txId, entityCode, bankName, accountNumber, amountVnd, transferContent,
                    senderName, txTimestamp, matchStatus, matchedRequestId, matchedDeviceCode,
                    "", 0L, sourceChannel, note);
        }

        public BankTransactionItem(
                String txId,
                String entityCode,
                String bankName,
                String accountNumber,
                long amountVnd,
                String transferContent,
                String senderName,
                String txTimestamp,
                String matchStatus,
                String matchedRequestId,
                String matchedDeviceCode,
                String issuedTier,
                long requiredAmountVnd,
                String sourceChannel,
                String note) {
            this.txId = normalizeNfc(txId);
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.bankName = normalizeNfc(bankName);
            this.accountNumber = normalizeNfc(accountNumber);
            this.amountVnd = Math.max(0L, amountVnd);
            this.transferContent = normalizeNfc(transferContent);
            this.senderName = normalizeNfc(senderName);
            this.txTimestamp = normalizeNfc(txTimestamp);
            this.matchStatus = normalizeBankStatus(matchStatus);
            this.matchedRequestId = normalizeNfc(matchedRequestId);
            this.matchedDeviceCode = matchedDeviceCode == null || matchedDeviceCode.trim().isEmpty()
                    ? "" : normalizeDeviceCode(matchedDeviceCode);
            this.issuedTier = normalizeNfc(issuedTier).toUpperCase(Locale.US);
            this.requiredAmountVnd = Math.max(0L, requiredAmountVnd);
            this.sourceChannel = normalizeNfc(sourceChannel);
            this.note = normalizeMultilineNfc(note);
        }

        public static String normalizeBankStatus(String raw) {
            String st = normalizeNfc(raw).toUpperCase(Locale.US);
            if ("AUTO_ACTIVATED".equals(st) || BANK_MATCH_AUTO.equals(st)) {
                return BANK_MATCH_AUTO;
            }
            if (BANK_MATCH_WAIT_PIN.equals(st)) {
                return BANK_MATCH_WAIT_PIN;
            }
            if (BANK_MATCH_MANUAL.equals(st)) {
                return BANK_MATCH_MANUAL;
            }
            if (BANK_MATCH_PARTIAL.equals(st)) {
                return BANK_MATCH_PARTIAL;
            }
            if ("IGNORED_ACCOUNT".equals(st) || BANK_MATCH_IGNORED.equals(st)) {
                return BANK_MATCH_IGNORED;
            }
            return BANK_MATCH_UNMATCHED;
        }

        public boolean isActionRequired() {
            return BANK_MATCH_UNMATCHED.equals(matchStatus) || BANK_MATCH_PARTIAL.equals(matchStatus);
        }

        public String getStatusBadge(boolean isEn) {
            if (BANK_MATCH_AUTO.equals(matchStatus)) {
                return isEn ? "✅ AUTO ACTIVATED" : "✅ ĐÃ TỰ KÍCH HOẠT";
            }
            if (BANK_MATCH_WAIT_PIN.equals(matchStatus)) {
                return isEn ? "⏳ MATCHED · WAIT PIN" : "⏳ ĐỦ TIỀN - CHỜ PIN";
            }
            if (BANK_MATCH_MANUAL.equals(matchStatus)) {
                return isEn ? "✓ MANUAL MATCHED" : "✓ ĐÃ KHỚP THỦ CÔNG";
            }
            if (BANK_MATCH_PARTIAL.equals(matchStatus)) {
                return isEn ? "⚠ PARTIAL AMOUNT" : "⚠ THIẾU TIỀN";
            }
            if (BANK_MATCH_IGNORED.equals(matchStatus)) {
                return isEn ? "⊘ NON-LICENSE / OTHER" : "⊘ KHÁC STK / NỘI BỘ";
            }
            return isEn ? "❓ UNMATCHED" : "❓ CHƯA RÕ MÃ MÁY";
        }

        public boolean matchesQuery(String lowerQuery) {
            if (lowerQuery == null || lowerQuery.isEmpty()) {
                return true;
            }
            return txId.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || bankName.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || accountNumber.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || transferContent.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || senderName.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || matchedRequestId.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || matchedDeviceCode.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || note.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || Long.toString(amountVnd).contains(lowerQuery);
        }

        public String buildZaloVerifyMessage(boolean isEn) {
            if (isEn) {
                return "BANK TRANSFER VERIFICATION (" + LegalInfo.getEntityShortName(entityCode) + ")\n"
                        + "• Bank Account: " + bankName + " " + accountNumber + "\n"
                        + "• Amount Received: +" + formatVnd(amountVnd, true) + " (" + txTimestamp + ")\n"
                        + "• Content: " + transferContent + "\n"
                        + "Please confirm the Device Code (ANM-XXXX-XXXX-XXXX) and Tax ID for instant license activation & KCT E-Invoice.";
            }
            return "XÁC NHẬN KHOẢN CHUYỂN KHOẢN (" + LegalInfo.getEntityDisplayName(entityCode) + ")\n"
                    + "• Tài khoản nhận: " + bankName + " — STK " + accountNumber + "\n"
                    + "• Số tiền báo Có: +" + formatVnd(amountVnd, false) + " (" + txTimestamp + ")\n"
                    + "• Nội dung CK: " + transferContent + "\n"
                    + "Nhờ Quý Bác sĩ / Đơn vị phản hồi xác nhận Mã thiết bị (ANM-XXXX-XXXX-XXXX) và MST xuất hóa đơn KCT để Kế toán khớp lệnh kích hoạt ngay ạ.";
        }

        public BankTransactionItem withReconciledState(
                String newMatchStatus,
                String reqId,
                String devCode,
                String auditNote) {
            return new BankTransactionItem(
                    txId, entityCode, bankName, accountNumber, amountVnd, transferContent,
                    senderName, txTimestamp, newMatchStatus, reqId, devCode,
                    issuedTier, requiredAmountVnd, sourceChannel, auditNote
            );
        }

        public static BankTransactionItem fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            String stRaw = obj.optString("rawPortalStatus", obj.optString("matchStatus", BANK_MATCH_UNMATCHED));
            return new BankTransactionItem(
                    obj.optString("txId", ""),
                    obj.optString("entityCode", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    obj.optString("bankName", "ACB"),
                    obj.optString("accountNumber", "359061018"),
                    obj.optLong("amountVnd", 0L),
                    obj.optString("transferContent", ""),
                    obj.optString("senderName", ""),
                    obj.optString("txTimestamp", ""),
                    stRaw,
                    obj.optString("matchedRequestId", ""),
                    obj.optString("matchedDeviceCode", ""),
                    obj.optString("issuedTier", ""),
                    obj.optLong("requiredAmountVnd", 0L),
                    obj.optString("sourceChannel", "GMAIL_ACB_BRIDGE"),
                    obj.optString("note", "")
            );
        }
    }

    public static final class TaxLedgerKctItem {
        public final String ledgerId;
        public final String entityCode;
        public final String recordedAt;
        public final String txCategoryCode;
        public final String requestId;
        public final String deviceCode;
        public final String customerName;
        public final String buyerTaxId;
        public final String tier;
        public final long amountVnd;
        public final boolean zeroRevenuePcSwap;
        public final String einvoiceDraftId;
        public final String einvoiceStatus;
        public final String taxAuditNote;

        public TaxLedgerKctItem(
                String ledgerId,
                String entityCode,
                String recordedAt,
                String txCategoryCode,
                String requestId,
                String deviceCode,
                String customerName,
                String buyerTaxId,
                String tier,
                long amountVnd,
                boolean zeroRevenuePcSwap,
                String einvoiceDraftId,
                String einvoiceStatus,
                String taxAuditNote) {
            this.ledgerId = normalizeNfc(ledgerId);
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.recordedAt = normalizeNfc(recordedAt);
            String cat = normalizeNfc(txCategoryCode).toUpperCase(Locale.US);
            this.txCategoryCode = cat.isEmpty()
                    ? (zeroRevenuePcSwap ? "CAP_DOI_PC_BAO_HANH_0D" : "CAP_MOI_KCT")
                    : cat;
            this.requestId = normalizeNfc(requestId);
            this.deviceCode = normalizeDeviceCode(deviceCode);
            this.customerName = normalizeNfc(customerName);
            this.buyerTaxId = normalizeTaxOrDvqhns(buyerTaxId);
            this.tier = normalizeTier(tier);
            this.amountVnd = Math.max(0L, amountVnd);
            this.zeroRevenuePcSwap = zeroRevenuePcSwap;
            this.einvoiceDraftId = normalizeNfc(einvoiceDraftId);
            this.einvoiceStatus = normalizeNfc(einvoiceStatus).toUpperCase(Locale.US);
            this.taxAuditNote = normalizeMultilineNfc(taxAuditNote);
        }

        public boolean matchesQuery(String lowerQuery) {
            if (lowerQuery == null || lowerQuery.isEmpty()) {
                return true;
            }
            return ledgerId.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || txCategoryCode.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || requestId.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || deviceCode.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || customerName.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || buyerTaxId.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || einvoiceDraftId.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || taxAuditNote.toLowerCase(Locale.getDefault()).contains(lowerQuery);
        }

        public String getCategoryBadge(boolean isEn) {
            if (zeroRevenuePcSwap || "CAP_DOI_PC_BAO_HANH_0D".equals(txCategoryCode)) {
                return isEn ? "0 VND WARRANTY SWAP" : "ĐỔI PC BẢO HÀNH 0 Đ";
            }
            if (txCategoryCode.contains("NANG_CAP")) {
                return isEn ? "UPGRADE (KCT)" : "NÂNG CẤP GÓI (KCT)";
            }
            if (txCategoryCode.contains("GIA_HAN")) {
                return isEn ? "RENEWAL (KCT)" : "GIA HẠN (KCT)";
            }
            return isEn ? "NEW LICENSE (KCT)" : "CẤP MỚI (KCT)";
        }

        public static TaxLedgerKctItem fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            boolean isZeroSwap = obj.optBoolean("zeroRevenuePcSwap", false);
            return new TaxLedgerKctItem(
                    obj.optString("ledgerId", ""),
                    obj.optString("entityCode", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    obj.optString("recordedAt", ""),
                    obj.optString("txCategoryCode", isZeroSwap ? "CAP_DOI_PC_BAO_HANH_0D" : "CAP_MOI_KCT"),
                    obj.optString("requestId", ""),
                    obj.optString("deviceCode", ""),
                    obj.optString("customerName", ""),
                    obj.optString("buyerTaxId", ""),
                    obj.optString("tier", TIER_PRO1),
                    obj.optLong("amountVnd", 0L),
                    isZeroSwap,
                    obj.optString("einvoiceDraftId", ""),
                    obj.optString("einvoiceStatus", ""),
                    obj.optString("taxAuditNote", "")
            );
        }
    }

    public static final class EinvoiceDraftItem {
        public final String draftId;
        public final String entityCode;
        public final String createdAt;
        public final String status;
        public final String refCode;
        public final String templateNo;
        public final String series;
        public final String receiptNo;
        public final String buyerUnitName;
        public final String buyerTaxId;
        public final String buyerAddress;
        public final String buyerEmail;
        public final String itemName;
        public final int qty;
        public final long unitPriceVnd;
        public final long amountVnd;
        public final String syncNote;

        public EinvoiceDraftItem(
                String draftId,
                String entityCode,
                String createdAt,
                String status,
                String refCode,
                String templateNo,
                String series,
                String receiptNo,
                String buyerUnitName,
                String buyerTaxId,
                String buyerAddress,
                String buyerEmail,
                String itemName,
                int qty,
                long unitPriceVnd,
                long amountVnd,
                String syncNote) {
            this.draftId = normalizeNfc(draftId);
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.createdAt = normalizeNfc(createdAt);
            String st = normalizeNfc(status).toUpperCase(Locale.US);
            this.status = st.isEmpty() ? EINV_READY_EXCEL : st;
            this.refCode = normalizeNfc(refCode);
            this.templateNo = normalizeNfc(templateNo).isEmpty() ? "1" : normalizeNfc(templateNo);
            String defSeries = LegalInfo.ENTITY_CODE_NAM_THANH.equals(this.entityCode) ? "C26TNT" : "C26TAN";
            this.series = normalizeNfc(series).isEmpty() ? defSeries : normalizeNfc(series);
            this.receiptNo = normalizeNfc(receiptNo);
            this.buyerUnitName = normalizeNfc(buyerUnitName);
            this.buyerTaxId = normalizeTaxOrDvqhns(buyerTaxId);
            this.buyerAddress = normalizeNfc(buyerAddress);
            this.buyerEmail = normalizeNfc(buyerEmail);
            this.itemName = normalizeNfc(itemName);
            this.qty = Math.max(1, qty);
            this.unitPriceVnd = Math.max(0L, unitPriceVnd);
            this.amountVnd = Math.max(0L, amountVnd);
            this.syncNote = normalizeMultilineNfc(syncNote);
        }

        public boolean isPendingCloudPush() {
            return EINV_DRAFT_LOCAL.equals(status) || EINV_READY_EXCEL.equals(status);
        }

        public boolean isSavedOnEinvoiceWeb() {
            return EINV_WEB_SAVED.equals(status) || EINV_PUSHED_WS.equals(status) || EINV_EXPORTED_DONE.equals(status);
        }

        public boolean matchesQuery(String lowerQuery) {
            if (lowerQuery == null || lowerQuery.isEmpty()) {
                return true;
            }
            return draftId.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || refCode.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || series.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || receiptNo.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || buyerUnitName.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || buyerTaxId.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || itemName.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || syncNote.toLowerCase(Locale.getDefault()).contains(lowerQuery);
        }

        public String getStatusBadge(boolean isEn) {
            if (EINV_WEB_SAVED.equals(status) || EINV_PUSHED_WS.equals(status)) {
                return isEn ? "CLOUD DRAFT SAVED" : "☁️ ĐÃ GHI NHÁP WEB";
            }
            if (EINV_EXPORTED_DONE.equals(status)) {
                return isEn ? "EXPORTED XLSX" : "ĐÃ XUẤT XLSX";
            }
            if (EINV_CANCELLED.equals(status)) {
                return isEn ? "CANCELLED" : "ĐÃ HỦY";
            }
            return isEn ? "WAITING PUSH (KCT)" : "CHỜ ĐẨY EINVOICE";
        }

        public EinvoiceDraftItem withUpdatedBuyerAndCloudPushed(
                String newBuyerUpper,
                String newBuyerTax,
                String newBuyerAddr,
                String newBuyerMail,
                String allocatedReceiptNo,
                String note) {
            return new EinvoiceDraftItem(
                    draftId,
                    entityCode,
                    createdAt,
                    EINV_WEB_SAVED,
                    refCode,
                    templateNo,
                    series,
                    allocatedReceiptNo == null || allocatedReceiptNo.isEmpty() ? receiptNo : allocatedReceiptNo,
                    newBuyerUpper == null || newBuyerUpper.isEmpty() ? buyerUnitName : newBuyerUpper,
                    newBuyerTax == null || newBuyerTax.isEmpty() ? buyerTaxId : newBuyerTax,
                    newBuyerAddr == null || newBuyerAddr.isEmpty() ? buyerAddress : newBuyerAddr,
                    newBuyerMail == null || newBuyerMail.isEmpty() ? buyerEmail : newBuyerMail,
                    itemName,
                    qty,
                    unitPriceVnd,
                    amountVnd,
                    note
            );
        }

        public static EinvoiceDraftItem fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            return new EinvoiceDraftItem(
                    obj.optString("draftId", ""),
                    obj.optString("entityCode", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    obj.optString("createdAt", ""),
                    obj.optString("status", EINV_READY_EXCEL),
                    obj.optString("refCode", ""),
                    obj.optString("templateNo", "1"),
                    obj.optString("series", ""),
                    obj.optString("receiptNo", ""),
                    obj.optString("buyerUnitName", ""),
                    obj.optString("buyerTaxId", ""),
                    obj.optString("buyerAddress", ""),
                    obj.optString("buyerEmail", ""),
                    obj.optString("itemName", ""),
                    obj.optInt("qty", 1),
                    obj.optLong("unitPriceVnd", 0L),
                    obj.optLong("amountVnd", 0L),
                    obj.optString("syncNote", "")
            );
        }
    }

    public static final class ContractReceivableItem {
        public final String contractNo;
        public final String entityCode;
        public final String customerName;
        public final String customerTaxId;
        public final String projectTitle;
        public final long totalContractVnd;
        public final long collectedVnd;
        public final long outstandingVnd;
        public final String dueDateIso;
        public final int daysUntilDue;
        public final boolean handoverDelivered;
        public final boolean bbntUploaded;
        public final String status;
        public final String note;

        public ContractReceivableItem(
                String contractNo,
                String entityCode,
                String customerName,
                String customerTaxId,
                String projectTitle,
                long totalContractVnd,
                long collectedVnd,
                long outstandingVnd,
                String dueDateIso,
                int daysUntilDue,
                boolean handoverDelivered,
                boolean bbntUploaded,
                String status,
                String note) {
            this.contractNo = normalizeNfc(contractNo);
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.customerName = normalizeNfc(customerName);
            this.customerTaxId = normalizeTaxOrDvqhns(customerTaxId);
            this.projectTitle = normalizeNfc(projectTitle);
            this.totalContractVnd = Math.max(0L, totalContractVnd);
            this.collectedVnd = Math.max(0L, collectedVnd);
            this.outstandingVnd = Math.max(0L, outstandingVnd);
            this.dueDateIso = normalizeNfc(dueDateIso);
            this.daysUntilDue = daysUntilDue;
            this.handoverDelivered = handoverDelivered;
            this.bbntUploaded = bbntUploaded;
            String st = normalizeNfc(status).toUpperCase(Locale.US);
            if (st.isEmpty()) {
                if (this.outstandingVnd <= 0L) {
                    st = DEBT_SETTLED;
                } else if (daysUntilDue < 0) {
                    st = DEBT_OVERDUE;
                } else if (daysUntilDue <= 7) {
                    st = DEBT_DUE_SOON;
                } else {
                    st = DEBT_ON_SCHEDULE;
                }
            }
            this.status = st;
            this.note = normalizeMultilineNfc(note);
        }

        public boolean isOverdue() {
            return outstandingVnd > 0L && (DEBT_OVERDUE.equals(status) || daysUntilDue < 0);
        }

        public boolean isDueSoon() {
            return outstandingVnd > 0L && !isOverdue() && (DEBT_DUE_SOON.equals(status) || daysUntilDue <= 7);
        }

        public boolean isMissingBbntAfterHandover() {
            return handoverDelivered && !bbntUploaded;
        }

        public boolean matchesQuery(String lowerQuery) {
            if (lowerQuery == null || lowerQuery.isEmpty()) {
                return true;
            }
            return contractNo.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || customerName.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || customerTaxId.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || projectTitle.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || note.toLowerCase(Locale.getDefault()).contains(lowerQuery);
        }

        public String getStatusBadge(boolean isEn) {
            if (outstandingVnd <= 0L || DEBT_SETTLED.equals(status)) {
                return isEn ? "SETTLED" : "ĐÃ TẤT TOÁN";
            }
            if (isOverdue()) {
                return isEn ? ("OVERDUE " + Math.abs(daysUntilDue) + "D")
                        : ("QUÁ HẠN " + Math.abs(daysUntilDue) + " NGÀY");
            }
            if (isDueSoon()) {
                return isEn ? ("DUE IN " + daysUntilDue + "D")
                        : ("ĐẾN HẠN SAU " + daysUntilDue + "N");
            }
            return isEn ? "ON SCHEDULE" : "TRONG HẠN";
        }

        public String buildZaloPaymentReminder(boolean isEn) {
            String corp = LegalInfo.getEntityDisplayName(entityCode);
            String bank = LegalInfo.getEntityBankSummary(entityCode);
            if (isEn) {
                return "PAYMENT SCHEDULE REMINDER — " + corp + "\n"
                        + "• Contract No: " + contractNo + " (" + projectTitle + ")\n"
                        + "• Customer: " + customerName + "\n"
                        + "• Total Value: " + formatVnd(totalContractVnd, true)
                        + " | Paid: " + formatVnd(collectedVnd, true) + "\n"
                        + "• Balance Due: " + formatVnd(outstandingVnd, true) + " (Due date: " + dueDateIso + ")\n"
                        + "• Beneficiary Account: " + bank;
            }
            return "THÔNG BÁO ĐỐI CHIẾU ĐỢT THANH TOÁN HỢP ĐỒNG\n"
                    + "• Đơn vị cung cấp: " + corp + "\n"
                    + "• Số Hợp đồng: " + contractNo + " (" + projectTitle + ")\n"
                    + "• Quý Đơn vị: " + customerName + "\n"
                    + "• Tổng giá trị HĐ: " + formatVnd(totalContractVnd, false)
                    + " | Đã thanh toán: " + formatVnd(collectedVnd, false) + "\n"
                    + "• Số tiền đến kỳ thanh toán: " + formatVnd(outstandingVnd, false)
                    + " (Hạn thanh toán: " + dueDateIso + ")\n"
                    + "• Tài khoản thụ hưởng: " + bank;
        }

        public static ContractReceivableItem fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            long total = obj.optLong("totalContractVnd", 0L);
            long coll = obj.optLong("collectedVnd", 0L);
            long out = obj.has("outstandingVnd") ? obj.optLong("outstandingVnd", 0L) : Math.max(0L, total - coll);
            return new ContractReceivableItem(
                    obj.optString("contractNo", ""),
                    obj.optString("entityCode", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    obj.optString("customerName", ""),
                    obj.optString("customerTaxId", ""),
                    obj.optString("projectTitle", ""),
                    total,
                    coll,
                    out,
                    obj.optString("dueDateIso", ""),
                    obj.optInt("daysUntilDue", 15),
                    obj.optBoolean("handoverDelivered", false),
                    obj.optBoolean("bbntUploaded", true),
                    obj.optString("status", ""),
                    obj.optString("note", "")
            );
        }
    }

    public static final class RevokedKeyItem {
        public final String revokeId;
        public final String entityCode;
        public final String deviceCode;
        public final String customerName;
        public final String tier;
        public final String revokedAt;
        public final String revokedBy;
        public final String reason;
        public final String replacedByDeviceCode;

        public RevokedKeyItem(
                String revokeId,
                String entityCode,
                String deviceCode,
                String customerName,
                String tier,
                String revokedAt,
                String revokedBy,
                String reason,
                String replacedByDeviceCode) {
            this.revokeId = normalizeNfc(revokeId);
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.deviceCode = normalizeDeviceCode(deviceCode);
            this.customerName = normalizeNfc(customerName);
            this.tier = normalizeTier(tier);
            this.revokedAt = normalizeNfc(revokedAt);
            this.revokedBy = normalizeNfc(revokedBy);
            this.reason = normalizeMultilineNfc(reason);
            this.replacedByDeviceCode = replacedByDeviceCode == null || replacedByDeviceCode.trim().isEmpty()
                    ? "" : normalizeDeviceCode(replacedByDeviceCode);
        }

        public boolean matchesQuery(String lowerQuery) {
            if (lowerQuery == null || lowerQuery.isEmpty()) {
                return true;
            }
            return revokeId.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || deviceCode.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || customerName.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || reason.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || replacedByDeviceCode.toLowerCase(Locale.getDefault()).contains(lowerQuery)
                    || revokedBy.toLowerCase(Locale.getDefault()).contains(lowerQuery);
        }

        public static RevokedKeyItem fromJson(JSONObject obj) {
            if (obj == null) {
                return null;
            }
            return new RevokedKeyItem(
                    obj.optString("revokeId", ""),
                    obj.optString("entityCode", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    obj.optString("deviceCode", ""),
                    obj.optString("customerName", ""),
                    obj.optString("tier", TIER_PRO1),
                    obj.optString("revokedAt", ""),
                    obj.optString("revokedBy", ""),
                    obj.optString("reason", ""),
                    obj.optString("replacedByDeviceCode", "")
            );
        }
    }

    public static final class EntityFinancialSummary {
        public final String entityCode;
        public final String bankAccountShort;
        public final long inflowTodayVnd;
        public final long inflowWeekVnd;
        public final long inflowMonthVnd;
        public final int unmatchedBankTxCount;
        public final long unmatchedBankAmountVnd;
        public final int pendingEinvoiceDraftCount;
        public final int webSavedEinvoiceCount;
        public final long receivableDueSoonVnd;
        public final long receivableOverdueVnd;
        public final int overdueContractCount;
        public final int missingBbntContractCount;
        public final int openLicenseQueueCount;
        public final int escalatedApprovalCount;
        public final int replacePcPendingCount;
        public final int remainingBatchSeatsCount;

        public EntityFinancialSummary(
                String entityCode,
                String bankAccountShort,
                long inflowTodayVnd,
                long inflowWeekVnd,
                long inflowMonthVnd,
                int unmatchedBankTxCount,
                long unmatchedBankAmountVnd,
                int pendingEinvoiceDraftCount,
                int webSavedEinvoiceCount,
                long receivableDueSoonVnd,
                long receivableOverdueVnd,
                int overdueContractCount,
                int missingBbntContractCount,
                int openLicenseQueueCount,
                int escalatedApprovalCount,
                int replacePcPendingCount,
                int remainingBatchSeatsCount) {
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.bankAccountShort = normalizeNfc(bankAccountShort);
            this.inflowTodayVnd = Math.max(0L, inflowTodayVnd);
            this.inflowWeekVnd = Math.max(0L, inflowWeekVnd);
            this.inflowMonthVnd = Math.max(0L, inflowMonthVnd);
            this.unmatchedBankTxCount = Math.max(0, unmatchedBankTxCount);
            this.unmatchedBankAmountVnd = Math.max(0L, unmatchedBankAmountVnd);
            this.pendingEinvoiceDraftCount = Math.max(0, pendingEinvoiceDraftCount);
            this.webSavedEinvoiceCount = Math.max(0, webSavedEinvoiceCount);
            this.receivableDueSoonVnd = Math.max(0L, receivableDueSoonVnd);
            this.receivableOverdueVnd = Math.max(0L, receivableOverdueVnd);
            this.overdueContractCount = Math.max(0, overdueContractCount);
            this.missingBbntContractCount = Math.max(0, missingBbntContractCount);
            this.openLicenseQueueCount = Math.max(0, openLicenseQueueCount);
            this.escalatedApprovalCount = Math.max(0, escalatedApprovalCount);
            this.replacePcPendingCount = Math.max(0, replacePcPendingCount);
            this.remainingBatchSeatsCount = Math.max(0, remainingBatchSeatsCount);
        }

        public long getTotalOutstandingReceivablesVnd() {
            return receivableDueSoonVnd + receivableOverdueVnd;
        }

        public static EntityFinancialSummary emptyFor(String entityCode) {
            String norm = LegalInfo.normalizeEntityCode(entityCode);
            String bk = LegalInfo.ENTITY_CODE_NAM_THANH.equals(norm)
                    ? "MB 363155969"
                    : "ACB / MB 359061018";
            return new EntityFinancialSummary(
                    norm, bk, 0L, 0L, 0L, 0, 0L, 0, 0, 0L, 0L, 0, 0, 0, 0, 0, 0
            );
        }

        public static EntityFinancialSummary fromJson(JSONObject obj, String fallbackEntity) {
            if (obj == null) {
                return emptyFor(fallbackEntity);
            }
            String norm = LegalInfo.normalizeEntityCode(obj.optString("entityCode", fallbackEntity));
            String defaultBank = LegalInfo.ENTITY_CODE_NAM_THANH.equals(norm)
                    ? "MB 363155969"
                    : "ACB / MB 359061018";
            return new EntityFinancialSummary(
                    norm,
                    obj.optString("bankAccountShort", defaultBank),
                    obj.optLong("inflowTodayVnd", 0L),
                    obj.optLong("inflowWeekVnd", 0L),
                    obj.optLong("inflowMonthVnd", 0L),
                    obj.optInt("unmatchedBankTxCount", 0),
                    obj.optLong("unmatchedBankAmountVnd", 0L),
                    obj.optInt("pendingEinvoiceDraftCount", 0),
                    obj.optInt("webSavedEinvoiceCount", 0),
                    obj.optLong("receivableDueSoonVnd", 0L),
                    obj.optLong("receivableOverdueVnd", 0L),
                    obj.optInt("overdueContractCount", 0),
                    obj.optInt("missingBbntContractCount", 0),
                    obj.optInt("openLicenseQueueCount", 0),
                    obj.optInt("escalatedApprovalCount", 0),
                    obj.optInt("replacePcPendingCount", 0),
                    obj.optInt("remainingBatchSeatsCount", 0)
            );
        }
    }

    public static final class DualEntityExecutiveSnapshot {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean offlineDemoData;
        public final String fetchedAtHm;
        public final long fetchedAtEpochMs;
        public final String message;
        public final EntityFinancialSummary anNguyen;
        public final EntityFinancialSummary namThanh;

        public DualEntityExecutiveSnapshot(
                boolean ok,
                boolean sessionRevoked,
                boolean offlineDemoData,
                String fetchedAtHm,
                long fetchedAtEpochMs,
                String message,
                EntityFinancialSummary anNguyen,
                EntityFinancialSummary namThanh) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.offlineDemoData = offlineDemoData;
            this.fetchedAtHm = normalizeNfc(fetchedAtHm);
            this.fetchedAtEpochMs = fetchedAtEpochMs;
            this.message = normalizeMultilineNfc(message);
            this.anNguyen = anNguyen != null ? anNguyen : EntityFinancialSummary.emptyFor(LegalInfo.ENTITY_CODE_AN_NGUYEN);
            this.namThanh = namThanh != null ? namThanh : EntityFinancialSummary.emptyFor(LegalInfo.ENTITY_CODE_NAM_THANH);
        }

        public EntityFinancialSummary getForEntity(String entityCode) {
            if (LegalInfo.ENTITY_CODE_NAM_THANH.equalsIgnoreCase(entityCode)) {
                return namThanh;
            }
            return anNguyen;
        }

        public long getConsolidatedInflowTodayVnd(boolean includeAn, boolean includeNt) {
            return (includeAn ? anNguyen.inflowTodayVnd : 0L)
                    + (includeNt ? namThanh.inflowTodayVnd : 0L);
        }

        public long getConsolidatedInflowWeekVnd(boolean includeAn, boolean includeNt) {
            return (includeAn ? anNguyen.inflowWeekVnd : 0L)
                    + (includeNt ? namThanh.inflowWeekVnd : 0L);
        }

        public long getConsolidatedInflowMonthVnd(boolean includeAn, boolean includeNt) {
            return (includeAn ? anNguyen.inflowMonthVnd : 0L)
                    + (includeNt ? namThanh.inflowMonthVnd : 0L);
        }

        public long getConsolidatedOverdueVnd(boolean includeAn, boolean includeNt) {
            return (includeAn ? anNguyen.receivableOverdueVnd : 0L)
                    + (includeNt ? namThanh.receivableOverdueVnd : 0L);
        }

        public long getConsolidatedDueSoonVnd(boolean includeAn, boolean includeNt) {
            return (includeAn ? anNguyen.receivableDueSoonVnd : 0L)
                    + (includeNt ? namThanh.receivableDueSoonVnd : 0L);
        }

        public int getConsolidatedUnmatchedBankCount(boolean includeAn, boolean includeNt) {
            return (includeAn ? anNguyen.unmatchedBankTxCount : 0)
                    + (includeNt ? namThanh.unmatchedBankTxCount : 0);
        }

        public int getConsolidatedPendingEinvoiceCount(boolean includeAn, boolean includeNt) {
            return (includeAn ? anNguyen.pendingEinvoiceDraftCount : 0)
                    + (includeNt ? namThanh.pendingEinvoiceDraftCount : 0);
        }

        public int getConsolidatedEscalatedCount(boolean includeAn, boolean includeNt) {
            return (includeAn ? anNguyen.escalatedApprovalCount : 0)
                    + (includeNt ? namThanh.escalatedApprovalCount : 0);
        }

        public String buildZaloExecutiveReport(boolean includeAn, boolean includeNt, boolean isEn) {
            StringBuilder sb = new StringBuilder();
            if (isEn) {
                sb.append("📊 EXECUTIVE CASHFLOW & RECEIVABLES SNAPSHOT (").append(fetchedAtHm).append(")\n");
                if (includeAn && includeNt) {
                    sb.append("• Consolidated Today Inflow: ")
                            .append(formatVnd(getConsolidatedInflowTodayVnd(true, true), true)).append("\n");
                    sb.append("• Consolidated Month Inflow: ")
                            .append(formatVnd(getConsolidatedInflowMonthVnd(true, true), true)).append("\n");
                }
                if (includeAn) {
                    sb.append("\n[1] ").append(LegalInfo.AN_COMPANY_NAME_VI).append(" (").append(LegalInfo.AN_TAX_ID).append(")\n")
                            .append("  - Bank (").append(anNguyen.bankAccountShort).append("): Today ")
                            .append(formatVnd(anNguyen.inflowTodayVnd, true))
                            .append(" | Month ").append(formatVnd(anNguyen.inflowMonthVnd, true)).append("\n")
                            .append("  - Unmatched Credits: ").append(anNguyen.unmatchedBankTxCount)
                            .append(" | Pending KCT Drafts: ").append(anNguyen.pendingEinvoiceDraftCount).append("\n")
                            .append("  - Receivables: Overdue ").append(formatVnd(anNguyen.receivableOverdueVnd, true))
                            .append(" | Due Soon ").append(formatVnd(anNguyen.receivableDueSoonVnd, true)).append("\n");
                }
                if (includeNt) {
                    sb.append("\n[2] ").append(LegalInfo.NT_COMPANY_NAME_VI).append(" (").append(LegalInfo.NT_TAX_ID).append(")\n")
                            .append("  - Bank (").append(namThanh.bankAccountShort).append("): Today ")
                            .append(formatVnd(namThanh.inflowTodayVnd, true))
                            .append(" | Month ").append(formatVnd(namThanh.inflowMonthVnd, true)).append("\n")
                            .append("  - Unmatched Credits: ").append(namThanh.unmatchedBankTxCount)
                            .append(" | Pending KCT Drafts: ").append(namThanh.pendingEinvoiceDraftCount).append("\n")
                            .append("  - Receivables: Overdue ").append(formatVnd(namThanh.receivableOverdueVnd, true))
                            .append(" | Due Soon ").append(formatVnd(namThanh.receivableDueSoonVnd, true));
                }
                return sb.toString().trim();
            }

            sb.append("📊 TỔNG QUAN DÒNG TIỀN & CÔNG NỢ (").append(fetchedAtHm).append(")\n");
            if (includeAn && includeNt) {
                sb.append("• Tổng thu báo Có hôm nay (2 công ty): ")
                        .append(formatVnd(getConsolidatedInflowTodayVnd(true, true), false)).append("\n");
                sb.append("• Tổng thu lũy kế tháng (2 công ty): ")
                        .append(formatVnd(getConsolidatedInflowMonthVnd(true, true), false)).append("\n");
            }
            if (includeAn) {
                sb.append("\n[1] ").append(LegalInfo.AN_COMPANY_NAME_VI).append(" (MST: ").append(LegalInfo.AN_TAX_ID).append(")\n")
                        .append("  - Ngân hàng (").append(anNguyen.bankAccountShort).append("): Hôm nay ")
                        .append(formatVnd(anNguyen.inflowTodayVnd, false))
                        .append(" | Tháng ").append(formatVnd(anNguyen.inflowMonthVnd, false)).append("\n")
                        .append("  - Báo Có chưa khớp: ").append(anNguyen.unmatchedBankTxCount)
                        .append(" | HĐ nháp KCT chờ đẩy: ").append(anNguyen.pendingEinvoiceDraftCount).append("\n")
                        .append("  - Công nợ phải thu: Quá hạn ").append(formatVnd(anNguyen.receivableOverdueVnd, false))
                        .append(" | Sắp đến hạn ").append(formatVnd(anNguyen.receivableDueSoonVnd, false)).append("\n");
            }
            if (includeNt) {
                sb.append("\n[2] ").append(LegalInfo.NT_COMPANY_NAME_VI).append(" (MST: ").append(LegalInfo.NT_TAX_ID).append(")\n")
                        .append("  - Ngân hàng (").append(namThanh.bankAccountShort).append("): Hôm nay ")
                        .append(formatVnd(namThanh.inflowTodayVnd, false))
                        .append(" | Tháng ").append(formatVnd(namThanh.inflowMonthVnd, false)).append("\n")
                        .append("  - Báo Có chưa khớp: ").append(namThanh.unmatchedBankTxCount)
                        .append(" | HĐ nháp KCT chờ đẩy: ").append(namThanh.pendingEinvoiceDraftCount).append("\n")
                        .append("  - Công nợ phải thu: Quá hạn ").append(formatVnd(namThanh.receivableOverdueVnd, false))
                        .append(" | Sắp đến hạn ").append(formatVnd(namThanh.receivableDueSoonVnd, false));
            }
            return sb.toString().trim();
        }
    }

    public static final class AccountingWorkspaceSnapshot {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean offlineDemoData;
        public final String entityCode;
        public final String fetchedAtHm;
        public final long fetchedAtEpochMs;
        public final String message;

        public final List<BankTransactionItem> bankTransactions;
        public final List<TaxLedgerKctItem> taxLedgerEntries;
        public final List<EinvoiceDraftItem> einvoiceDrafts;
        public final List<ContractReceivableItem> receivables;
        public final List<RevokedKeyItem> revokedKeys;

        public final int autoActivatedBankCount;
        public final int waitPinBankCount;
        public final int partialBankCount;
        public final int manualMatchedBankCount;
        public final int unmatchedBankCount;
        public final long unmatchedBankAmountVnd;
        public final int pendingEinvoiceCount;
        public final int webSavedEinvoiceCount;
        public final int overdueReceivablesCount;
        public final int missingBbntCount;
        public final long totalKctRevenueVnd;
        public final int zeroRevenueSwapCount;

        public AccountingWorkspaceSnapshot(
                boolean ok,
                boolean sessionRevoked,
                boolean offlineDemoData,
                String entityCode,
                String fetchedAtHm,
                long fetchedAtEpochMs,
                String message,
                List<BankTransactionItem> bankTransactions,
                List<TaxLedgerKctItem> taxLedgerEntries,
                List<EinvoiceDraftItem> einvoiceDrafts,
                List<ContractReceivableItem> receivables,
                List<RevokedKeyItem> revokedKeys) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.offlineDemoData = offlineDemoData;
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.fetchedAtHm = normalizeNfc(fetchedAtHm);
            this.fetchedAtEpochMs = fetchedAtEpochMs;
            this.message = normalizeMultilineNfc(message);

            this.bankTransactions = bankTransactions == null
                    ? Collections.<BankTransactionItem>emptyList()
                    : Collections.unmodifiableList(new ArrayList<BankTransactionItem>(bankTransactions));
            this.taxLedgerEntries = taxLedgerEntries == null
                    ? Collections.<TaxLedgerKctItem>emptyList()
                    : Collections.unmodifiableList(new ArrayList<TaxLedgerKctItem>(taxLedgerEntries));
            this.einvoiceDrafts = einvoiceDrafts == null
                    ? Collections.<EinvoiceDraftItem>emptyList()
                    : Collections.unmodifiableList(new ArrayList<EinvoiceDraftItem>(einvoiceDrafts));
            this.receivables = receivables == null
                    ? Collections.<ContractReceivableItem>emptyList()
                    : Collections.unmodifiableList(new ArrayList<ContractReceivableItem>(receivables));
            this.revokedKeys = revokedKeys == null
                    ? Collections.<RevokedKeyItem>emptyList()
                    : Collections.unmodifiableList(new ArrayList<RevokedKeyItem>(revokedKeys));

            int autoCnt = 0;
            int waitPinCnt = 0;
            int partCnt = 0;
            int manCnt = 0;
            int unm = 0;
            long unmVnd = 0L;
            for (BankTransactionItem tx : this.bankTransactions) {
                if (BANK_MATCH_AUTO.equals(tx.matchStatus)) {
                    autoCnt++;
                } else if (BANK_MATCH_WAIT_PIN.equals(tx.matchStatus)) {
                    waitPinCnt++;
                } else if (BANK_MATCH_MANUAL.equals(tx.matchStatus)) {
                    manCnt++;
                } else if (BANK_MATCH_PARTIAL.equals(tx.matchStatus)) {
                    partCnt++;
                }
                if (tx.isActionRequired()) {
                    unm++;
                    unmVnd += tx.amountVnd;
                }
            }
            int pEinv = 0;
            int wEinv = 0;
            for (EinvoiceDraftItem dr : this.einvoiceDrafts) {
                if (dr.isPendingCloudPush()) {
                    pEinv++;
                } else if (dr.isSavedOnEinvoiceWeb()) {
                    wEinv++;
                }
            }
            int ovd = 0;
            int noBbnt = 0;
            for (ContractReceivableItem cr : this.receivables) {
                if (cr.isOverdue()) {
                    ovd++;
                }
                if (cr.isMissingBbntAfterHandover()) {
                    noBbnt++;
                }
            }
            long kctSum = 0L;
            int zeroSwaps = 0;
            for (TaxLedgerKctItem tl : this.taxLedgerEntries) {
                if (tl.zeroRevenuePcSwap) {
                    zeroSwaps++;
                } else {
                    kctSum += tl.amountVnd;
                }
            }

            this.autoActivatedBankCount = autoCnt;
            this.waitPinBankCount = waitPinCnt;
            this.partialBankCount = partCnt;
            this.manualMatchedBankCount = manCnt;
            this.unmatchedBankCount = unm;
            this.unmatchedBankAmountVnd = unmVnd;
            this.pendingEinvoiceCount = pEinv;
            this.webSavedEinvoiceCount = wEinv;
            this.overdueReceivablesCount = ovd;
            this.missingBbntCount = noBbnt;
            this.totalKctRevenueVnd = kctSum;
            this.zeroRevenueSwapCount = zeroSwaps;
        }

        public String buildTaxLedgerCsvAuditReport(boolean isEn) {
            StringBuilder sb = new StringBuilder();
            sb.append(isEn ? "TAX_LEDGER_KCT AUDIT SUMMARY (" : "BÁO CÁO ĐỐI CHIẾU SỔ THUẾ PHẦN MỀM KCT (")
                    .append(LegalInfo.getEntityDisplayName(entityCode))
                    .append(" - MST ").append(LegalInfo.getEntityTaxId(entityCode)).append(")\n");
            sb.append(isEn ? "• Total KCT Software Revenue: " : "• Tổng doanh thu phần mềm KCT: ")
                    .append(formatVnd(totalKctRevenueVnd, isEn))
                    .append(isEn ? " | 0 VND Warranty PC Swaps: " : " | Số ca Đổi PC bảo hành 0 đ: ")
                    .append(zeroRevenueSwapCount).append("\n");
            sb.append("LedgerID | Timestamp | Category | DeviceCode | BuyerTaxID | Customer | AmountKCT | EInvoice\n");
            for (TaxLedgerKctItem tl : taxLedgerEntries) {
                sb.append(tl.ledgerId).append(" | ")
                        .append(tl.recordedAt).append(" | ")
                        .append(tl.txCategoryCode).append(" | ")
                        .append(tl.deviceCode).append(" | ")
                        .append(tl.buyerTaxId.isEmpty() ? "N/A" : tl.buyerTaxId).append(" | ")
                        .append(tl.customerName).append(" | ")
                        .append(tl.amountVnd).append(" | ")
                        .append(tl.einvoiceDraftId.isEmpty() ? "0D_SWAP" : (tl.einvoiceDraftId + " [" + tl.einvoiceStatus + "]"))
                        .append("\n");
            }
            return sb.toString().trim();
        }
    }

    public static final class AccountingActionResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean offlineDemoData;
        public final int affectedCount;
        public final String referenceId;
        public final String newStatus;
        public final String message;

        public AccountingActionResult(
                boolean ok,
                boolean sessionRevoked,
                boolean offlineDemoData,
                int affectedCount,
                String referenceId,
                String newStatus,
                String message) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.offlineDemoData = offlineDemoData;
            this.affectedCount = Math.max(0, affectedCount);
            this.referenceId = normalizeNfc(referenceId);
            this.newStatus = normalizeNfc(newStatus);
            this.message = normalizeMultilineNfc(message);
        }
    }

    public static final class ManagerSignActionResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final boolean pinRejected;
        public final boolean offlineDemoData;
        public final String actionType;
        public final String targetId;
        public final String issuedAnm4Preview;
        public final String revokedDeviceCode;
        public final String message;

        public ManagerSignActionResult(
                boolean ok,
                boolean sessionRevoked,
                boolean pinRejected,
                boolean offlineDemoData,
                String actionType,
                String targetId,
                String issuedAnm4Preview,
                String revokedDeviceCode,
                String message) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.pinRejected = pinRejected;
            this.offlineDemoData = offlineDemoData;
            this.actionType = normalizeNfc(actionType);
            this.targetId = normalizeNfc(targetId);
            this.issuedAnm4Preview = normalizeNfc(issuedAnm4Preview);
            this.revokedDeviceCode = normalizeNfc(revokedDeviceCode);
            this.message = normalizeMultilineNfc(message);
        }
    }

    public static final class TodoInboxItem {
        public final String todoId;
        public final String severity;
        public final String entityCode;
        public final String actionTarget;
        public final int badgeCount;
        public final long amountHintVnd;
        public final String title;
        public final String subtitle;
        public final String referenceId;
        public final String customerHint;

        public TodoInboxItem(
                String todoId,
                String severity,
                String entityCode,
                String actionTarget,
                int badgeCount,
                long amountHintVnd,
                String title,
                String subtitle,
                String referenceId,
                String customerHint) {
            this.todoId = normalizeNfc(todoId);
            String sev = normalizeNfc(severity).toUpperCase(Locale.US);
            this.severity = sev.isEmpty() ? TODO_SEV_ACTION : sev;
            String ent = normalizeNfc(entityCode).toUpperCase(Locale.US);
            this.entityCode = "BOTH".equals(ent) ? "BOTH" : LegalInfo.normalizeEntityCode(ent);
            this.actionTarget = normalizeNfc(actionTarget);
            this.badgeCount = Math.max(0, badgeCount);
            this.amountHintVnd = Math.max(0L, amountHintVnd);
            this.title = normalizeNfc(title);
            this.subtitle = normalizeMultilineNfc(subtitle);
            this.referenceId = normalizeNfc(referenceId);
            this.customerHint = normalizeNfc(customerHint);
        }
    }

    public static List<BankTransactionItem> parseBankTransactionsArray(JSONArray arr) {
        List<BankTransactionItem> list = new ArrayList<BankTransactionItem>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            BankTransactionItem item = BankTransactionItem.fromJson(arr.optJSONObject(i));
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }

    public static List<TaxLedgerKctItem> parseTaxLedgerKctArray(JSONArray arr) {
        List<TaxLedgerKctItem> list = new ArrayList<TaxLedgerKctItem>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            TaxLedgerKctItem item = TaxLedgerKctItem.fromJson(arr.optJSONObject(i));
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }

    public static List<EinvoiceDraftItem> parseEinvoiceDraftsArray(JSONArray arr) {
        List<EinvoiceDraftItem> list = new ArrayList<EinvoiceDraftItem>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            EinvoiceDraftItem item = EinvoiceDraftItem.fromJson(arr.optJSONObject(i));
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }

    public static List<ContractReceivableItem> parseContractReceivablesArray(JSONArray arr) {
        List<ContractReceivableItem> list = new ArrayList<ContractReceivableItem>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            ContractReceivableItem item = ContractReceivableItem.fromJson(arr.optJSONObject(i));
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }

    public static List<RevokedKeyItem> parseRevokedKeysArray(JSONArray arr) {
        List<RevokedKeyItem> list = new ArrayList<RevokedKeyItem>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            RevokedKeyItem item = RevokedKeyItem.fromJson(arr.optJSONObject(i));
            if (item != null) {
                list.add(item);
            }
        }
        return list;
    }
}
