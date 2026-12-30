package com.annguyen.staff;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Locale;

/**
 * Cau hinh trung tam An Nguyen Staff Mobile v2.0.0 (Build 10 - Dong bo WebScript v9.6):
 * - An kin toan bo thong tin May chu OTA & Duong dan ket noi (niem phong mang byte XOR da lop,
 *   khong co giao dien/ham tuy chinh URL, tu dong loc xoa moi dau vet URL khoi thong bao loi).
 * - Chu ky kiem tra cap nhat chay ngam moi 4 tieng (00:00, 04:00, 08:00, 12:00, 16:00, 20:00)
 *   ket hop duy nhat 01 nut bam "Kiem tra cap nhat" tren giao dien.
 * - Chinh sach kho du lieu tam ma hoa cuc bo:
 *   + Mail cong ty (@annguyenmed.vn): Tai san toan bo thu trong 15 ngay gan nhat.
 *   + Toan bo tai nguyen & phan he khac: Luu tam vong doi 30 ngay (1 thang).
 * - Quy tac 1 Kenh Upload v9.6: Chi phan manh khi tep > 10 MB, toi da 4 MB / manh.
 */
public final class StaffConfig {

    public static final String APP_PACKAGE_ID = "com.annguyen.staff";
    public static final int APP_VERSION_CODE = 10;
    public static final String APP_SEMVER = "2.0.0";
    public static final String APP_VERSION_NAME = "2.0.0";

    // Kenh xac thuc chu ky so RSA-2048 cho goi cap nhat .apk (khong hien thi ten kenh len UI)
    public static final String OTA_RELEASE_CHANNEL = "Staff_Apk_Releases";
    public static final String OTA_SIGNATURE_PREFIX = "ANMAPK1";

    // Chu ky kiem tra phien ban moi chay ngam moi 4 tieng (giu alias OTA_EVEN_HOUR_STEP = 4)
    public static final int OTA_CHECK_INTERVAL_HOURS = 4;
    public static final int OTA_EVEN_HOUR_STEP = OTA_CHECK_INTERVAL_HOURS;
    public static final long OTA_CHECK_INTERVAL_MS = 4L * 60L * 60L * 1000L;
    public static final long MANUAL_UPDATE_DEBOUNCE_MS = 10L * 1000L;

    // Hang so tuong thich nguoc voi cac lop cu
    public static final int OTA_BASE_COOLDOWN_MINUTES = 0;
    public static final int OTA_STEP_COOLDOWN_MINUTES = 0;
    public static final int OTA_MAX_MANUAL_CHECKS_PER_DAY = 99;

    // Chinh sach Vong doi Co so du lieu tam & Tep tai nguyen tren Dien thoai (Giai doan 3)
    public static final int MAIL_PREFETCH_WINDOW_DAYS = 15;
    public static final long MAIL_PREFETCH_TTL_MS = 15L * 24L * 60L * 60L * 1000L;
    public static final int RESOURCE_CACHE_TTL_DAYS = 30;
    public static final long RESOURCE_CACHE_TTL_MS = 30L * 24L * 60L * 60L * 1000L;

    // Quy tac Phan manh 1 Kenh Upload & Duy tri Phien tuong tac SESS_13A (Giai doan 4 & 6)
    public static final long UPLOAD_CHUNK_THRESHOLD_BYTES = 10L * 1024L * 1024L; // > 10 MB moi cat manh
    public static final int UPLOAD_MAX_CHUNK_BYTES = 4 * 1024 * 1024;            // Toi da 4 MB / manh
    public static final long SLIDING_SESSION_TOUCH_INTERVAL_MS = 45L * 1000L;

    // 3 Nhom Vai tro Ban lam viec tuong thich nguoc
    public static final String ROLE_STAFF_TECH_CS = "STAFF_TECH_CS";
    public static final String ROLE_ACCOUNTANT = "ACCOUNTANT";
    public static final String ROLE_MANAGER_ADMIN = "MANAGER_ADMIN";

    // 7 Vai tro Chi tiet RBAC_13B dong bo WebScript v9.6
    public static final String V96_ROLE_ROOT_ADMIN = "ROOT_ADMIN";
    public static final String V96_ROLE_ADMIN = "ADMIN";
    public static final String V96_ROLE_ACCOUNTANT = "ACCOUNTANT";
    public static final String V96_ROLE_SALE = "SALE";
    public static final String V96_ROLE_WAREHOUSE = "WAREHOUSE";
    public static final String V96_ROLE_TECHNICIAN = "TECHNICIAN";
    public static final String V96_ROLE_CSKH = "CSKH";

    private static final String PREF_CONFIG_FILE = "annguyen_staff_endpoint_cfg";
    private static final String KEY_APP_LANG = "app_lang";
    private static final String KEY_MAIL_PREFETCH_DAYS = "mail_prefetch_days_v96";

    // Cac khoa cau hinh tuy chinh cu tu phien ban truoc -> Luon tu dong quet xoa sach
    private static final String LEGACY_KEY_CUSTOM_RELAY_URL = "custom_relay_url";
    private static final String LEGACY_KEY_CUSTOM_RELAY_TOKEN = "custom_relay_token";
    private static final String LEGACY_KEY_CUSTOM_RSA_PUB = "custom_rsa_pub_key";

    // Khoa cong khai RSA-2048 chinh thuc cua Cong ty An Nguyen (SHA256-16: 9752A2B926D29448)
    private static final String DEFAULT_EMBEDDED_RSA_PUBLIC_KEY =
            "<RSAKeyValue><Modulus>1udJuy925KHSBOtTIUP289ZaRbpyAsN2NAfesWKQ5NzMXmrxCpttWlXosLDiilskW3r/oWx6jjm8H/Msirm2bLrmjGpjhMUTN8hMiQExdWiYh+mUVOEcGuTmNYDqebl/WBcU1GgzFWYQV28pwP6AJCrtKpAjkDVuu1/ENX2oLraM/SZ9u2yMEa8CKLCFik2zOl8cbL/sfr4/o0RW76LnETpYw0y4YvkohROIGHIDgaF/DYgopGzp5ODj3FTmpvN1hxlGrFRNVTzKbAdPziLZbI7LCHkh9v0amraxb3q/jX4ZutOmlJQuSP18FAMwYuiRynNHLZe9aMIxGtuuQnl7BQ==</Modulus><Exponent>AQAB</Exponent></RSAKeyValue>";

    private static final int[] EMBEDDED_MASK = new int[]{
            0x5A, 0x3C, 0x9F, 0x17, 0xA5, 0x4F, 0xF5, 0x3A
    };

    private static final int[] EMBEDDED_URL_XOR = new int[]{
            0x32, 0x55, 0xD1, 0x30, 0xA2, 0xE4, 0x74, 0xDE,
            0xC1, 0x5A, 0xCF, 0x41, 0x89, 0x42, 0x4D, 0xEE,
            0xE5, 0xBE, 0xF2, 0x5C, 0x84, 0x00, 0xE8, 0xCE,
            0x8F, 0xC6, 0x00, 0x79, 0xEA, 0x74, 0xFC, 0xCA,
            0xD5, 0xF2, 0x6A, 0xA1, 0xFA, 0x18, 0xC2, 0x32,
            0xB0, 0xEE, 0x29, 0x8F, 0x3F, 0x61, 0xA2, 0x20,
            0x07, 0xFB, 0x7D, 0xAA, 0x26, 0x1B, 0xB3, 0x52,
            0x41, 0x31, 0x57, 0xE9, 0x5A, 0xEB, 0xAC, 0x5C,
            0x4C, 0x13, 0xA0, 0xEE, 0x7E, 0xCD, 0x73, 0x41,
            0x13, 0x13, 0xCF, 0x3B, 0x0E, 0x81, 0x45, 0xA7,
            0x7F, 0x6B, 0xBC, 0x49, 0x70, 0xC3, 0x3C, 0xD3,
            0xF6, 0x58, 0xC4, 0x07, 0x85, 0x97, 0x03, 0xCB,
            0xFE, 0x80, 0xE6, 0x56, 0xB5, 0x0A, 0x43, 0xF4,
            0xF9, 0x9A, 0xFE, 0x5B, 0xFE, 0x39, 0xE6, 0xD1,
            0x8F, 0x92
    };

    private static final int[] EMBEDDED_TOKEN_XOR = new int[]{
            0x19, 0x62, 0xD0, 0x72, 0xE8, 0xEF, 0x69, 0xC8,
            0x82, 0x18, 0xFD
    };

    private StaffConfig() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_CONFIG_FILE, Context.MODE_PRIVATE);
    }

    /**
     * Xoa sach moi tuy chinh URL / Token / Khoa RSA cu neu con ton dong trong bo nho may.
     */
    public static void purgeLegacyCustomOverrides(Context ctx) {
        if (ctx == null) {
            return;
        }
        SharedPreferences sp = prefs(ctx);
        if (sp.contains(LEGACY_KEY_CUSTOM_RELAY_URL)
                || sp.contains(LEGACY_KEY_CUSTOM_RELAY_TOKEN)
                || sp.contains(LEGACY_KEY_CUSTOM_RSA_PUB)) {
            sp.edit()
                    .remove(LEGACY_KEY_CUSTOM_RELAY_URL)
                    .remove(LEGACY_KEY_CUSTOM_RELAY_TOKEN)
                    .remove(LEGACY_KEY_CUSTOM_RSA_PUB)
                    .apply();
        }
    }

    /**
     * Tuy chinh so ngay tai san Mail cong ty (mac dinh 15 ngay de mo doc tuc thi, cho phep 7..30 ngay).
     */
    public static int getConfiguredMailPrefetchDays(Context ctx) {
        if (ctx == null) {
            return MAIL_PREFETCH_WINDOW_DAYS;
        }
        int saved = prefs(ctx).getInt(KEY_MAIL_PREFETCH_DAYS, MAIL_PREFETCH_WINDOW_DAYS);
        if (saved < 7) {
            return 7;
        }
        if (saved > 30) {
            return 30;
        }
        return saved;
    }

    public static void setConfiguredMailPrefetchDays(Context ctx, int days) {
        if (ctx == null) {
            return;
        }
        int clamped = Math.max(7, Math.min(30, days));
        prefs(ctx).edit().putInt(KEY_MAIL_PREFETCH_DAYS, clamped).apply();
    }

    /**
     * Chuan hoa vai tro chi tiet RBAC_13B cua WebScript v9.6.
     */
    public static String normalizeV96Role(String raw) {
        if (raw == null) {
            return V96_ROLE_CSKH;
        }
        String u = raw.trim().toUpperCase(Locale.US);
        if (V96_ROLE_ROOT_ADMIN.equals(u) || "DIRECTOR".equals(u) || "GIAM_DOC".equals(u) || "CEO".equals(u)) {
            return V96_ROLE_ROOT_ADMIN;
        }
        if (V96_ROLE_ADMIN.equals(u) || ROLE_MANAGER_ADMIN.equals(u) || "SUB_ADMIN".equals(u) || "MANAGER".equals(u)) {
            return V96_ROLE_ADMIN;
        }
        if (V96_ROLE_ACCOUNTANT.equals(u) || "KE_TOAN".equals(u) || "FINANCE".equals(u)) {
            return V96_ROLE_ACCOUNTANT;
        }
        if (V96_ROLE_WAREHOUSE.equals(u) || "THU_KHO".equals(u) || "WMS".equals(u)) {
            return V96_ROLE_WAREHOUSE;
        }
        if (V96_ROLE_TECHNICIAN.equals(u) || "KY_THUAT".equals(u) || "ENGINEER".equals(u)) {
            return V96_ROLE_TECHNICIAN;
        }
        if (V96_ROLE_SALE.equals(u) || "SALES".equals(u) || "KINH_DOANH".equals(u)) {
            return V96_ROLE_SALE;
        }
        return V96_ROLE_CSKH;
    }

    /**
     * Anh xa ve 3 nhom Ban lam viec chinh de tuong thich muot voi toan bo Activity hien co.
     */
    public static String normalizeRole(String raw) {
        String r96 = normalizeV96Role(raw);
        if (V96_ROLE_ROOT_ADMIN.equals(r96) || V96_ROLE_ADMIN.equals(r96)) {
            return ROLE_MANAGER_ADMIN;
        }
        if (V96_ROLE_ACCOUNTANT.equals(r96)) {
            return ROLE_ACCOUNTANT;
        }
        return ROLE_STAFF_TECH_CS;
    }

    public static String getV96RoleDisplayName(String rawRole, boolean isEn) {
        String r = normalizeV96Role(rawRole);
        if (V96_ROLE_ROOT_ADMIN.equals(r)) {
            return isEn ? "Board of Directors (Root Admin)" : "Ban Giám đốc (Quản trị tối cao)";
        }
        if (V96_ROLE_ADMIN.equals(r)) {
            return isEn ? "System Manager / Admin" : "Quản lý Điều hành";
        }
        if (V96_ROLE_ACCOUNTANT.equals(r)) {
            return isEn ? "Accounting · AMIS & E-Invoice" : "Kế toán · AMIS & Hóa đơn";
        }
        if (V96_ROLE_WAREHOUSE.equals(r)) {
            return isEn ? "Warehouse & Inventory (WMS)" : "Thủ kho & Vật tư (WMS)";
        }
        if (V96_ROLE_TECHNICIAN.equals(r)) {
            return isEn ? "Clinical Engineer & Field Tech" : "Kỹ sư Thiết bị & Bảo hành";
        }
        if (V96_ROLE_SALE.equals(r)) {
            return isEn ? "Sales & Bidding (e-GP)" : "Kinh doanh & Dự thầu";
        }
        return isEn ? "Customer Support & Licensing" : "CSKH & Hồ sơ Bản quyền";
    }

    public static String getRoleDisplayName(String role, boolean isEn) {
        String norm = normalizeRole(role);
        if (ROLE_MANAGER_ADMIN.equals(norm)) {
            return isEn ? "Manager / Director" : "Quản lý / Ban Giám đốc";
        }
        if (ROLE_ACCOUNTANT.equals(norm)) {
            return isEn ? "Accountant & Billing" : "Kế toán & Hóa đơn";
        }
        return isEn ? "Sales / Support / Technical" : "Kinh doanh / CSKH / Kỹ thuật";
    }

    public static String getRoleShortBadge(String role, boolean isEn) {
        String r96 = normalizeV96Role(role);
        if (V96_ROLE_ROOT_ADMIN.equals(r96) || V96_ROLE_ADMIN.equals(r96)) {
            return isEn ? "DIRECTOR · ADMIN" : "BAN GIÁM ĐỐC";
        }
        if (V96_ROLE_ACCOUNTANT.equals(r96)) {
            return isEn ? "ACCOUNTING" : "KẾ TOÁN";
        }
        if (V96_ROLE_WAREHOUSE.equals(r96)) {
            return isEn ? "WAREHOUSE" : "KHO WMS";
        }
        if (V96_ROLE_TECHNICIAN.equals(r96)) {
            return isEn ? "ENGINEER" : "KỸ THUẬT";
        }
        if (V96_ROLE_SALE.equals(r96)) {
            return isEn ? "SALES" : "KINH DOANH";
        }
        return isEn ? "CS · TECH" : "CSKH · KỸ THUẬT";
    }

    public static String getAppLang(Context ctx) {
        String saved = prefs(ctx).getString(KEY_APP_LANG, "vi");
        return "en".equalsIgnoreCase(saved) ? "en" : "vi";
    }

    public static void setAppLang(Context ctx, String lang) {
        String clean = "en".equalsIgnoreCase(lang) ? "en" : "vi";
        prefs(ctx).edit().putString(KEY_APP_LANG, clean).apply();
    }

    public static boolean isEnglish(Context ctx) {
        return "en".equals(getAppLang(ctx));
    }

    private static String decodeXorArray(int[] encoded) {
        byte[] out = new byte[encoded.length];
        for (int i = 0; i < encoded.length; i++) {
            int maskByte = EMBEDDED_MASK[i % EMBEDDED_MASK.length] ^ ((i * 29) & 0xFF);
            out[i] = (byte) ((encoded[i] ^ maskByte) & 0xFF);
        }
        return new String(out, StandardCharsets.UTF_8).trim();
    }

    // Chi phuc vu ket noi ngam trong noi bo package com.annguyen.staff — Khong hien thi len UI
    static String getDefaultRelayUrl() {
        return decodeXorArray(EMBEDDED_URL_XOR);
    }

    static String getDefaultRelayToken() {
        return decodeXorArray(EMBEDDED_TOKEN_XOR);
    }

    public static String getActiveRelayUrl(Context ctx) {
        purgeLegacyCustomOverrides(ctx);
        return decodeXorArray(EMBEDDED_URL_XOR);
    }

    public static String getActiveRelayToken(Context ctx) {
        purgeLegacyCustomOverrides(ctx);
        return decodeXorArray(EMBEDDED_TOKEN_XOR);
    }

    public static String getConfiguredRsaPublicKeyRaw(Context ctx) {
        purgeLegacyCustomOverrides(ctx);
        return DEFAULT_EMBEDDED_RSA_PUBLIC_KEY;
    }

    /**
     * Bo loc bao mat an moi duong dan URL, ten mien may chu, ma trien khai AKfycb...,
     * hoac thuat ngu OTA Server / Relay / CDN khoi moi thong bao hien thi cho nguoi dung.
     */
    public static String scrubEndpointAndOtaSecrets(String rawMessage, boolean isEn) {
        if (rawMessage == null || rawMessage.trim().isEmpty()) {
            return isEn
                    ? "Connection temporarily interrupted. Please try again."
                    : "Kết nối tạm thời gián đoạn. Vui lòng thử lại.";
        }
        String cleaned = rawMessage
                // Xoa moi URL http:// hoac https://
                .replaceAll("(?i)https?://\\S+", "")
                // Xoa ma deployment AKfycb... neu xuat hien trong exception
                .replaceAll("AKfycb[A-Za-z0-9_-]+", "")
                // Xoa cac ten mien ky thuat trong exception DNS / SSL (khong chua chuoi nhay cam trong DEX)
                .replaceAll("(?i)[a-z0-9.-]+\\.(?:googleapis|googleusercontent|google)\\.com(?:/\\S*)?", "")
                // Thay the cac cum tu OTA Server / Relay / CDN thanh nhan nghiep vu trung tinh
                .replaceAll("(?i)\\b(?:OTA\\s+Relay|OTA\\s+Server|Relay\\s+Server|Drive\\s+Relay|HTTPS\\s+CDN|External\\s+CDN)\\b",
                        isEn ? "An Nguyen System" : "hệ thống An Nguyên")
                .replaceAll("\\s{2,}", " ")
                .trim();

        if (cleaned.isEmpty()
                || "Unable to resolve host \"\": No address associated with hostname".equalsIgnoreCase(cleaned)
                || cleaned.toLowerCase(Locale.US).contains("unable to resolve host")
                || cleaned.toLowerCase(Locale.US).contains("failed to connect to")) {
            return isEn
                    ? "Network unavailable. Working from encrypted local storage."
                    : "Mạng tạm thời gián đoạn. Ứng dụng đang sử dụng dữ liệu lưu tạm trên máy.";
        }
        return cleaned;
    }

    public static PublicKey parseRsaPublicKey(String keyText) throws GeneralSecurityException {
        if (keyText == null || keyText.trim().isEmpty()) {
            throw new GeneralSecurityException("Missing RSA-2048 public key.");
        }
        String trimmed = keyText.trim();
        KeyFactory kf = KeyFactory.getInstance("RSA");

        if (trimmed.contains("<Modulus>") && trimmed.contains("</Modulus>")) {
            String modB64 = extractXmlTagValue(trimmed, "Modulus");
            String expB64 = extractXmlTagValue(trimmed, "Exponent");
            if (expB64.isEmpty()) {
                expB64 = "AQAB";
            }
            byte[] modBytes = Base64.decode(modB64, Base64.DEFAULT);
            byte[] expBytes = Base64.decode(expB64, Base64.DEFAULT);
            BigInteger modulus = new BigInteger(1, modBytes);
            BigInteger exponent = new BigInteger(1, expBytes);
            return kf.generatePublic(new RSAPublicKeySpec(modulus, exponent));
        }

        String cleanB64 = trimmed
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] derBytes = Base64.decode(cleanB64, Base64.DEFAULT);
        return kf.generatePublic(new X509EncodedKeySpec(derBytes));
    }

    private static String extractXmlTagValue(String xml, String tag) {
        String open = "<" + tag + ">";
        String close = "</" + tag + ">";
        int s = xml.indexOf(open);
        int e = xml.indexOf(close);
        if (s < 0 || e <= s) {
            return "";
        }
        return xml.substring(s + open.length(), e).replaceAll("\\s+", "");
    }

    public static String buildCanonicalOtaSigningPayload(
            int versionCode,
            String semVer,
            String sha256HexUpper,
            long fileSizeBytes) {
        return OTA_SIGNATURE_PREFIX + "|"
                + APP_PACKAGE_ID + "|"
                + versionCode + "|"
                + (semVer == null ? "" : semVer.trim()) + "|"
                + (sha256HexUpper == null ? "" : sha256HexUpper.trim().toUpperCase(Locale.US)) + "|"
                + fileSizeBytes;
    }

    public static boolean verifyOtaPackageSignature(
            Context ctx,
            int versionCode,
            String semVer,
            String sha256HexUpper,
            long fileSizeBytes,
            String signatureB64OrB64u) throws GeneralSecurityException {
        if (signatureB64OrB64u == null || signatureB64OrB64u.trim().isEmpty()) {
            return false;
        }
        PublicKey pubKey = parseRsaPublicKey(getConfiguredRsaPublicKeyRaw(ctx));
        String canonical = buildCanonicalOtaSigningPayload(versionCode, semVer, sha256HexUpper, fileSizeBytes);
        byte[] sigBytes = decodeFlexibleBase64(signatureB64OrB64u.trim());

        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(pubKey);
        verifier.update(canonical.getBytes(StandardCharsets.UTF_8));
        return verifier.verify(sigBytes);
    }

    public static byte[] decodeFlexibleBase64(String raw) {
        String normalized = raw.trim().replace('-', '+').replace('_', '/');
        int mod = normalized.length() % 4;
        if (mod == 2) {
            normalized += "==";
        } else if (mod == 3) {
            normalized += "=";
        }
        return Base64.decode(normalized, Base64.DEFAULT);
    }

    public static String sha256HexUpper(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format(Locale.US, "%02X", b & 0xFF));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return "";
        }
    }
}
