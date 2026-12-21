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
 * Cau hinh trung tam cua An Nguyen Staff Mobile (v1.3.0 Official - Build 4):
 * - Quan ly phien ban, nhom vai tro (CSKH/Ky thuat, Ke toan, Quan ly/GD), ngon ngu VI/EN.
 * - Giai ma XOR cho Endpoint Google Apps Script Relay & Secret Token.
 * - Nap khoa cong khai RSA-2048 va xac thuc chuoi ky so OTA chuan ANMAPK1.
 */
public final class StaffConfig {

    public static final String APP_PACKAGE_ID = "com.annguyen.staff";
    public static final int APP_VERSION_CODE = 4;
    public static final String APP_SEMVER = "1.3.0";
    public static final String APP_VERSION_NAME = "1.3.0";

    public static final String OTA_RELEASE_CHANNEL = "Staff_Apk_Releases";
    public static final String OTA_SIGNATURE_PREFIX = "ANMAPK1";

    public static final int OTA_BASE_COOLDOWN_MINUTES = 5;
    public static final int OTA_STEP_COOLDOWN_MINUTES = 5;
    public static final int OTA_MAX_MANUAL_CHECKS_PER_DAY = 10;

    public static final String ROLE_STAFF_TECH_CS = "STAFF_TECH_CS";
    public static final String ROLE_ACCOUNTANT = "ACCOUNTANT";
    public static final String ROLE_MANAGER_ADMIN = "MANAGER_ADMIN";

    private static final String PREF_CONFIG_FILE = "annguyen_staff_endpoint_cfg";
    private static final String KEY_APP_LANG = "app_lang";
    private static final String KEY_CUSTOM_RELAY_URL = "custom_relay_url";
    private static final String KEY_CUSTOM_RELAY_TOKEN = "custom_relay_token";
    private static final String KEY_CUSTOM_RSA_PUB = "custom_rsa_pub_key";

    private static final String DEFAULT_EMBEDDED_RSA_PUBLIC_KEY =
            "<RSAKeyValue><Modulus>oF97rKvcPVdYvHahksCbM/0YjeXwuVHsghq8Ii4b6WLGhwLRMnV2p5LbJgsGBYvq9NF6V6u8r3NEAyuA/yPRGnMDYYnJlJaYNPimiZJUaXskX/vMZR+cBxA3SZUnAuf72MacQkX4Pqit1ezl12qum0aRhK5gnadcB9up9/D2xPbMpoJrymZ1zU6X4jtANkmqKlBlafsk41JVLRKH9HCzSZrQUs3P2+zMzHfvBfBjMEBsPrgIZQmhzFcPykjdwlRWilIzq2TRR7VpjV8GbHjlU1Xc/yIhE5yLrmp7V21L5UJDViRabK01tiEn+fBnF6xOf4CG4l6mdU2RdR/GjQ0uUw==</Modulus><Exponent>AQAB</Exponent></RSAKeyValue>";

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

    private static final String RETIRED_TOKEN_V1_SHA256 =
            "578D6CD1D6DB1B78144B3B9E2CF829CC85CDBAD4F81E2B7BAFFC7E0142A75967";

    private StaffConfig() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_CONFIG_FILE, Context.MODE_PRIVATE);
    }

    public static String normalizeRole(String raw) {
        if (raw == null) {
            return ROLE_STAFF_TECH_CS;
        }
        String u = raw.trim().toUpperCase(Locale.US);
        if (ROLE_MANAGER_ADMIN.equals(u) || "ADMIN".equals(u) || "MANAGER".equals(u) || "DIRECTOR".equals(u)) {
            return ROLE_MANAGER_ADMIN;
        }
        if (ROLE_ACCOUNTANT.equals(u) || "KE_TOAN".equals(u) || "FINANCE".equals(u)) {
            return ROLE_ACCOUNTANT;
        }
        return ROLE_STAFF_TECH_CS;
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
        String norm = normalizeRole(role);
        if (ROLE_MANAGER_ADMIN.equals(norm)) {
            return isEn ? "MANAGER" : "QUẢN LÝ";
        }
        if (ROLE_ACCOUNTANT.equals(norm)) {
            return isEn ? "ACCOUNTING" : "KẾ TOÁN";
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

    public static String getDefaultRelayUrl() {
        return decodeXorArray(EMBEDDED_URL_XOR);
    }

    public static String getDefaultRelayToken() {
        return decodeXorArray(EMBEDDED_TOKEN_XOR);
    }

    public static boolean isUsingCustomRelayEndpoint(Context ctx) {
        String custom = prefs(ctx).getString(KEY_CUSTOM_RELAY_URL, "");
        return custom != null && custom.trim().startsWith("https://");
    }

    public static String getActiveRelayUrl(Context ctx) {
        String custom = prefs(ctx).getString(KEY_CUSTOM_RELAY_URL, "");
        if (custom != null && custom.trim().startsWith("https://")) {
            return custom.trim();
        }
        return getDefaultRelayUrl();
    }

    public static String getActiveRelayToken(Context ctx) {
        String custom = prefs(ctx).getString(KEY_CUSTOM_RELAY_TOKEN, "");
        if (custom != null && !custom.trim().isEmpty()) {
            String trimmed = custom.trim();
            if (!RETIRED_TOKEN_V1_SHA256.equals(sha256HexUpper(trimmed.getBytes(StandardCharsets.UTF_8)))) {
                return trimmed;
            }
            prefs(ctx).edit().remove(KEY_CUSTOM_RELAY_TOKEN).apply();
        }
        return getDefaultRelayToken();
    }

    public static void saveCustomRelayEndpoint(Context ctx, String httpsUrl, String relayToken) {
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (httpsUrl == null || httpsUrl.trim().isEmpty()) {
            ed.remove(KEY_CUSTOM_RELAY_URL);
        } else {
            ed.putString(KEY_CUSTOM_RELAY_URL, httpsUrl.trim());
        }
        if (relayToken == null || relayToken.trim().isEmpty()) {
            ed.remove(KEY_CUSTOM_RELAY_TOKEN);
        } else {
            ed.putString(KEY_CUSTOM_RELAY_TOKEN, relayToken.trim());
        }
        ed.apply();
    }

    public static void resetToEmbeddedRelayEndpoint(Context ctx) {
        prefs(ctx).edit()
                .remove(KEY_CUSTOM_RELAY_URL)
                .remove(KEY_CUSTOM_RELAY_TOKEN)
                .apply();
    }

    public static void saveCustomRsaPublicKey(Context ctx, String xmlOrPemKey) {
        if (xmlOrPemKey == null || xmlOrPemKey.trim().isEmpty()) {
            prefs(ctx).edit().remove(KEY_CUSTOM_RSA_PUB).apply();
        } else {
            prefs(ctx).edit().putString(KEY_CUSTOM_RSA_PUB, xmlOrPemKey.trim()).apply();
        }
    }

    public static String getConfiguredRsaPublicKeyRaw(Context ctx) {
        String custom = prefs(ctx).getString(KEY_CUSTOM_RSA_PUB, "");
        if (custom != null && !custom.trim().isEmpty()) {
            return custom.trim();
        }
        return DEFAULT_EMBEDDED_RSA_PUBLIC_KEY;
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
