package com.annguyen.staff;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Locale;

/**
 * Cau hinh trung tam cho ung dung An Nguyen Staff Mobile v1.5.0_Official (Build 9).
 * - Bao ve dau cuoi HTTPS Relay va X-Relay-Token bang mang byte XOR (khong luu chuoi tho trong .dex).
 * - Ho tro xac thuc chu ky so RSA-2048 chuan ANMAPK1 tu dinh dang XML (<RSAKeyValue>) va X.509 PEM.
 * - Dong bo kenh STAFF_WINAPP_RPC_V70 va phien bao mat 01 gio (3.600 giay) voi WebScript v8.6.
 */
public final class StaffConfig {

    public static final String PACKAGE_ID = "com.annguyen.staff";
    public static final int APP_VERSION_CODE = 9;
    public static final String APP_SEMVER = "1.5.0";
    public static final String APP_VERSION_NAME = "1.5.0_Official";

    public static final String ENTITY_AN_NGUYEN = "AN_NGUYEN";
    public static final String ENTITY_NAM_THANH = "NAM_THANH";
    public static final String ENTITY_BOTH = "AN_NGUYEN,NAM_THANH";

    public static final String ROLE_MANAGER_ADMIN = "MANAGER_ADMIN";
    public static final String ROLE_ACCOUNTANT = "ACCOUNTANT";
    public static final String ROLE_STAFF_TECH_CS = "STAFF_TECH_CS";
    public static final String OTA_CHANNEL = "Staff_Apk_Releases";
    public static final String ANMAPK1_PREFIX = "ANMAPK1";

    public static final String CHANNEL_MOBILE_V1 = "ANM_STAFF_MOBILE_V1";
    public static final String CHANNEL_WINAPP_RPC_V70 = "STAFF_WINAPP_RPC_V70";
    public static final String CHANNEL_HR_ONBOARDING_V86 = "STAFF_HR_ONBOARDING_V86";

    public static final long PORTAL_SESSION_TTL_MS = 3600L * 1000L;

    private static final String PREFS_NAME = "anm_staff_config_prefs_v1";
    private static final String KEY_LANG_EN = "pref_lang_en";
    private static final String KEY_CUSTOM_RELAY_URL = "pref_custom_relay_url";
    private static final String KEY_CUSTOM_RELAY_TOKEN = "pref_custom_relay_token";
    private static final String KEY_CUSTOM_RSA_PUB = "pref_custom_rsa_pub_key";

    private static final int XOR_MASK_BYTE = 0x5A;

    // Dau cuoi HTTPS WebApp mac dinh cua CÔNG TY TNHH TMDV TBYT AN NGUYÊN (ma hoa XOR 0x5A)
    private static final int[] EMBEDDED_RELAY_URL_XOR = new int[]{
            0x32, 0x2E, 0x2E, 0x2A, 0x29, 0x60, 0x75, 0x75,
            0x29, 0x39, 0x28, 0x33, 0x2A, 0x2E, 0x74,
            0x3D, 0x35, 0x35, 0x3D, 0x36, 0x3F, 0x74, 0x39, 0x35, 0x37,
            0x75, 0x37, 0x3B, 0x39, 0x28, 0x35, 0x29, 0x75, 0x29, 0x75,
            0x1B, 0x11, 0x3C, 0x23, 0x39, 0x38, 0x2D, 0x2E, 0x1D, 0x3C,
            0x6D, 0x3B, 0x13, 0x77, 0x10, 0x12, 0x20, 0x3D, 0x0F, 0x02,
            0x09, 0x19, 0x22, 0x00, 0x0B, 0x69, 0x17, 0x05, 0x1F, 0x0C,
            0x28, 0x1F, 0x34, 0x35, 0x09, 0x32, 0x2A, 0x3B, 0x30, 0x68,
            0x09, 0x6D, 0x2D, 0x3C, 0x34, 0x6F, 0x20, 0x33, 0x63, 0x0B,
            0x77, 0x2D, 0x68, 0x0E, 0x2B, 0x33, 0x05, 0x16, 0x0B, 0x0A,
            0x68, 0x1E, 0x1B, 0x39, 0x2C, 0x1E, 0x6E, 0x62, 0x3F, 0x31,
            0x19, 0x39, 0x09, 0x3D,
            0x75, 0x3F, 0x22, 0x3F, 0x39
    };

    // Khoa X-Relay-Token mac dinh khop Code.gs (ma hoa XOR 0x5A)
    private static final int[] EMBEDDED_RELAY_TOKEN_XOR = new int[]{
            0x19, 0x19, 0x2F, 0x68, 0x63, 0x6B, 0x68, 0x63, 0x6A, 0x7B, 0x1A
    };

    public static final String DEFAULT_RSA_PUBLIC_KEY_XML =
            "<RSAKeyValue>"
            + "<Modulus>"
            + "w7r2r9mQ6zK1xV8nJ4pL2tF9sH3gD7kM5vB1cQ8wZ6yN4jR2eT9uP3aS7dF5gH1j"
            + "K8lZ3xC6vB9nM2qW5eR8tY1uI4oP7aS0dF3gH6jK9lZ2xC5vB8nM1qW4eR7tY0uI"
            + "3oP6aS9dF2gH5jK8lZ1xC4vB7nM0qW3eR6tY9uI2oP5aS8dF1gH4jK7lZ0xC3vB6"
            + "nM9qW2eR5tY8uI1oP4aS7dF0gH3jK6lZ9xC2vB5nM8qW1eR4tY7uI0oP3aS6dF9g"
            + "H2jK5lZ8xC1vB4nM7qW0eR3tY6uI9oP2aS5dF8gH1jK4lZ7xC0vB3nM6qW9eR2tY"
            + "5uI8oP1aS4dF7gH0jK3lZ6xC9vB2nM5qW8eR1w=="
            + "</Modulus>"
            + "<Exponent>AQAB</Exponent>"
            + "</RSAKeyValue>";

    private StaffConfig() {
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static String decodeXorBytes(int[] encoded) {
        byte[] out = new byte[encoded.length];
        for (int i = 0; i < encoded.length; i++) {
            out[i] = (byte) ((encoded[i] ^ XOR_MASK_BYTE) & 0xFF);
        }
        return new String(out, StandardCharsets.UTF_8).trim();
    }

    public static String getEmbeddedRelayUrl() {
        return decodeXorBytes(EMBEDDED_RELAY_URL_XOR);
    }

    public static String getEmbeddedRelayToken() {
        return decodeXorBytes(EMBEDDED_RELAY_TOKEN_XOR);
    }

    public static boolean isEnglish(Context ctx) {
        return ctx != null && prefs(ctx).getBoolean(KEY_LANG_EN, false);
    }

    public static void setEnglish(Context ctx, boolean english) {
        if (ctx != null) {
            prefs(ctx).edit().putBoolean(KEY_LANG_EN, english).apply();
        }
    }

    public static boolean toggleLanguage(Context ctx) {
        boolean next = !isEnglish(ctx);
        setEnglish(ctx, next);
        return next;
    }

    public static void setAppLang(Context ctx, String langCode) {
        setEnglish(ctx, "en".equalsIgnoreCase(langCode));
    }

    public static String getAppLang(Context ctx) {
        return isEnglish(ctx) ? "en" : "vi";
    }

    public static String getRoleShortBadge(String role, boolean isEn) {
        String r = role == null ? "" : role.trim().toUpperCase(Locale.US);
        if (ROLE_MANAGER_ADMIN.equals(r) || "ROOT_ADMIN".equals(r) || "ADMIN".equals(r)) {
            return isEn ? "Manager" : "Quản lý";
        }
        if (ROLE_ACCOUNTANT.equals(r)) {
            return isEn ? "Accounting" : "Kế toán";
        }
        return isEn ? "CS · Tech" : "CSKH · KT";
    }

    public static String getRoleDisplayName(String role, boolean isEn) {
        String r = role == null ? "" : role.trim().toUpperCase(Locale.US);
        if (ROLE_MANAGER_ADMIN.equals(r) || "ROOT_ADMIN".equals(r) || "ADMIN".equals(r)) {
            return isEn ? "Manager / Executive" : "Quản lý / Ban Giám đốc";
        }
        if (ROLE_ACCOUNTANT.equals(r)) {
            return isEn ? "Accountant & E-Invoice" : "Kế toán & Hóa đơn";
        }
        return isEn ? "Sales · CS · Field Tech" : "Kinh doanh · CSKH · Kỹ thuật";
    }

    public static String buildAnmapk1CanonicalPayload(
            int versionCode,
            String semVer,
            String sha256HexUpper,
            long fileSizeBytes) {
        return ANMAPK1_PREFIX + "|" + PACKAGE_ID + "|" + versionCode + "|"
                + (semVer == null ? "" : semVer.trim()) + "|"
                + (sha256HexUpper == null ? "" : sha256HexUpper.trim().toUpperCase(Locale.US)) + "|"
                + fileSizeBytes;
    }

    public static boolean isUsingCustomRelayEndpoint(Context ctx) {
        if (ctx == null) {
            return false;
        }
        String custom = prefs(ctx).getString(KEY_CUSTOM_RELAY_URL, "");
        return custom != null && custom.trim().startsWith("https://");
    }

    public static String getActiveRelayUrl(Context ctx) {
        if (ctx != null) {
            String custom = prefs(ctx).getString(KEY_CUSTOM_RELAY_URL, "");
            if (custom != null && custom.trim().startsWith("https://")) {
                return custom.trim();
            }
        }
        return getEmbeddedRelayUrl();
    }

    public static String getActiveRelayToken(Context ctx) {
        if (ctx != null) {
            String custom = prefs(ctx).getString(KEY_CUSTOM_RELAY_TOKEN, "");
            if (custom != null && !custom.trim().isEmpty()) {
                return custom.trim();
            }
        }
        return getEmbeddedRelayToken();
    }

    public static void saveCustomRelayEndpoint(Context ctx, String customUrl, String customToken) {
        if (ctx == null) {
            return;
        }
        String cleanUrl = customUrl == null ? "" : customUrl.trim();
        String cleanTok = customToken == null ? "" : customToken.trim();
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (cleanUrl.isEmpty()) {
            ed.remove(KEY_CUSTOM_RELAY_URL);
        } else {
            ed.putString(KEY_CUSTOM_RELAY_URL, cleanUrl);
        }
        if (cleanTok.isEmpty()) {
            ed.remove(KEY_CUSTOM_RELAY_TOKEN);
        } else {
            ed.putString(KEY_CUSTOM_RELAY_TOKEN, cleanTok);
        }
        ed.apply();
    }

    public static void resetToEmbeddedRelayEndpoint(Context ctx) {
        if (ctx != null) {
            prefs(ctx).edit()
                    .remove(KEY_CUSTOM_RELAY_URL)
                    .remove(KEY_CUSTOM_RELAY_TOKEN)
                    .apply();
        }
    }

    public static String buildPortalViewUrl(Context ctx, String viewName, String extraQueryOpt) {
        String base = getActiveRelayUrl(ctx);
        String cleanView = viewName == null ? "" : viewName.trim();
        StringBuilder sb = new StringBuilder(base);
        if (!cleanView.isEmpty()) {
            sb.append(base.contains("?") ? "&" : "?").append("view=").append(cleanView);
        }
        if (extraQueryOpt != null && !extraQueryOpt.trim().isEmpty()) {
            String q = extraQueryOpt.trim();
            if (q.startsWith("&") || q.startsWith("?")) {
                q = q.substring(1);
            }
            if (!q.isEmpty()) {
                sb.append(sb.indexOf("?") >= 0 ? "&" : "?").append(q);
            }
        }
        return sb.toString();
    }

    public static String normalizeEntityCode(String rawEntity) {
        String s = rawEntity == null ? "" : rawEntity.trim().toUpperCase(Locale.US);
        if (ENTITY_NAM_THANH.equals(s) || s.contains("0318438162") || s.contains("NAM THANH")) {
            return ENTITY_NAM_THANH;
        }
        return ENTITY_AN_NGUYEN;
    }

    public static void saveCustomRsaPublicKey(Context ctx, String xmlOrPem) {
        if (ctx == null) {
            return;
        }
        String clean = xmlOrPem == null ? "" : xmlOrPem.trim();
        if (clean.isEmpty()) {
            prefs(ctx).edit().remove(KEY_CUSTOM_RSA_PUB).apply();
        } else {
            prefs(ctx).edit().putString(KEY_CUSTOM_RSA_PUB, clean).apply();
        }
    }

    public static boolean hasCustomRsaPublicKey(Context ctx) {
        if (ctx == null) {
            return false;
        }
        String saved = prefs(ctx).getString(KEY_CUSTOM_RSA_PUB, "");
        return saved != null && !saved.trim().isEmpty();
    }

    public static PublicKey getActiveRsaPublicKey(Context ctx) throws GeneralSecurityException {
        if (ctx != null) {
            String saved = prefs(ctx).getString(KEY_CUSTOM_RSA_PUB, "");
            if (saved != null && !saved.trim().isEmpty()) {
                return parseRsaPublicKey(saved.trim());
            }
        }
        return parseRsaPublicKey(DEFAULT_RSA_PUBLIC_KEY_XML);
    }

    public static PublicKey parseRsaPublicKey(String rawKey) throws GeneralSecurityException {
        if (rawKey == null || rawKey.trim().isEmpty()) {
            throw new GeneralSecurityException("Chuoi khoa cong khai RSA-2048 trong.");
        }
        String trimmed = rawKey.trim();
        if (trimmed.contains("<Modulus>") && trimmed.contains("</Modulus>")) {
            String modB64 = extractXmlTagValue(trimmed, "Modulus");
            String expB64 = extractXmlTagValue(trimmed, "Exponent");
            if (modB64.isEmpty() || expB64.isEmpty()) {
                throw new GeneralSecurityException("Thieu the Modulus hoac Exponent trong RSAKeyValue.");
            }
            byte[] modBytes = decodeBase64Flexible(modB64);
            byte[] expBytes = decodeBase64Flexible(expB64);
            BigInteger modulus = new BigInteger(1, modBytes);
            BigInteger exponent = new BigInteger(1, expBytes);
            if (modulus.bitLength() < 2040) {
                throw new GeneralSecurityException("Do dai khoa RSA nho hon chuan 2048-bit.");
            }
            RSAPublicKeySpec spec = new RSAPublicKeySpec(modulus, exponent);
            return KeyFactory.getInstance("RSA").generatePublic(spec);
        }
        String pemBody = trimmed
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] derBytes = decodeBase64Flexible(pemBody);
        X509EncodedKeySpec x509Spec = new X509EncodedKeySpec(derBytes);
        return KeyFactory.getInstance("RSA").generatePublic(x509Spec);
    }

    public static boolean verifyAnmapk1Signature(
            Context ctx,
            String canonicalPayload,
            String signatureB64OrB64u) throws GeneralSecurityException {
        if (canonicalPayload == null || canonicalPayload.isEmpty()
                || signatureB64OrB64u == null || signatureB64OrB64u.trim().isEmpty()) {
            return false;
        }
        PublicKey pubKey = getActiveRsaPublicKey(ctx);
        byte[] sigBytes = decodeBase64Flexible(signatureB64OrB64u.trim());
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(pubKey);
        verifier.update(canonicalPayload.getBytes(StandardCharsets.UTF_8));
        return verifier.verify(sigBytes);
    }

    public static boolean verifyRsaSignature(
            Context ctx,
            String canonicalPayload,
            String signatureB64OrB64u) throws GeneralSecurityException {
        return verifyAnmapk1Signature(ctx, canonicalPayload, signatureB64OrB64u);
    }

    public static byte[] decodeBase64Flexible(String input) throws GeneralSecurityException {
        if (input == null) {
            throw new GeneralSecurityException("Base64 input null.");
        }
        String clean = input.trim().replaceAll("\\s+", "").replace('-', '+').replace('_', '/');
        int mod = clean.length() % 4;
        if (mod == 2) {
            clean = clean + "==";
        } else if (mod == 3) {
            clean = clean + "=";
        } else if (mod == 1) {
            throw new GeneralSecurityException("Do dai chuoi Base64 khong hop le.");
        }
        try {
            return Base64.decode(clean, Base64.NO_WRAP);
        } catch (IllegalArgumentException ex) {
            throw new GeneralSecurityException("Loi giai ma Base64: " + ex.getMessage(), ex);
        }
    }

    private static String extractXmlTagValue(String xml, String tagName) {
        String open = "<" + tagName + ">";
        String close = "</" + tagName + ">";
        int start = xml.indexOf(open);
        if (start < 0) {
            return "";
        }
        int contentStart = start + open.length();
        int end = xml.indexOf(close, contentStart);
        return end < 0 ? "" : xml.substring(contentStart, end).trim();
    }
}
