package com.annguyen.staff;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;

/**
 * Kho luu phien lam viec ma hoa phan cung AndroidKeyStore (AES-256-GCM)
 * ket hop ma PIN mo khoa nhanh 6 so (PBKDF2WithHmacSHA256) va co che tu khoa khi tam ngung.
 */
public final class SecureSessionStore {

    public static final int MAX_PIN_ATTEMPTS = 5;
    public static final long DEFAULT_AUTO_LOCK_TIMEOUT_MS = 5L * 60L * 1000L;

    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEYSTORE_ALIAS = "annguyen_staff_aes256_master_v1";
    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;

    private static final String PREF_VAULT = "annguyen_staff_secure_vault_v1";
    private static final String KEY_ENC_SESSION_BLOB = "enc_session_blob";
    private static final String KEY_PIN_SALT_B64 = "pin_salt_b64";
    private static final String KEY_PIN_HASH_B64 = "pin_hash_b64";
    private static final String KEY_PIN_FAIL_COUNT = "pin_fail_count";
    private static final String KEY_BIOMETRIC_ENABLED = "biometric_enabled";
    private static final String KEY_ALLOW_TEST_MODE = "allow_internal_test_mode";
    private static final String KEY_DEVICE_INSTALL_ID = "device_install_id";

    private static final int PBKDF2_ITERATIONS = 12000;
    private static final int PBKDF2_KEY_BITS = 256;

    // Trang thai mo khoa tren RAM (tu dong khoa lai khi process khoi dong moi hoac qua 5 phut chay nen)
    private static volatile boolean sUnlockedInMemory = false;
    private static volatile long sLastBackgroundElapsedMs = 0L;

    private SecureSessionStore() {}

    public static final class StaffSession {
        public final String staffId;
        public final String account;
        public final String fullName;
        public final String role;
        public final String activeEntity;
        public final String allowedEntitiesCsv;
        public final String sessionToken;
        public final String issuedAtIso;
        public final boolean offlineDemoMode;

        public StaffSession(
                String staffId,
                String account,
                String fullName,
                String role,
                String activeEntity,
                String allowedEntitiesCsv,
                String sessionToken,
                String issuedAtIso,
                boolean offlineDemoMode) {
            this.staffId = safeTrim(staffId);
            this.account = safeTrim(account);
            this.fullName = safeTrim(fullName);
            this.role = StaffConfig.normalizeRole(role);
            this.activeEntity = LegalInfo.normalizeEntityCode(activeEntity);
            String cleanAllowed = safeTrim(allowedEntitiesCsv);
            this.allowedEntitiesCsv = cleanAllowed.isEmpty()
                    ? LegalInfo.ENTITY_CODE_AN_NGUYEN
                    : cleanAllowed.toUpperCase(Locale.US);
            this.sessionToken = safeTrim(sessionToken);
            this.issuedAtIso = safeTrim(issuedAtIso);
            this.offlineDemoMode = offlineDemoMode;
        }

        public boolean canAccessEntity(String entityCode) {
            String target = LegalInfo.normalizeEntityCode(entityCode);
            if (StaffConfig.ROLE_MANAGER_ADMIN.equals(role) || StaffConfig.ROLE_ACCOUNTANT.equals(role)) {
                return true;
            }
            return allowedEntitiesCsv.contains(target);
        }

        public StaffSession withActiveEntity(String newEntity) {
            String norm = LegalInfo.normalizeEntityCode(newEntity);
            if (!canAccessEntity(norm)) {
                return this;
            }
            return new StaffSession(
                    staffId,
                    account,
                    fullName,
                    role,
                    norm,
                    allowedEntitiesCsv,
                    sessionToken,
                    issuedAtIso,
                    offlineDemoMode
            );
        }
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_VAULT, Context.MODE_PRIVATE);
    }

    public static synchronized String getOrCreateDeviceInstallId(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        String existing = sp.getString(KEY_DEVICE_INSTALL_ID, "");
        if (existing != null && existing.startsWith("ANM-MOB-") && existing.length() == 17) {
            return existing;
        }
        String rawHex = StaffConfig.sha256HexUpper(
                (UUID.randomUUID().toString() + "|" + Build.MODEL + "|" + System.nanoTime())
                        .getBytes(StandardCharsets.UTF_8)
        );
        String generated = "ANM-MOB-" + rawHex.substring(0, 4) + "-" + rawHex.substring(4, 8);
        sp.edit().putString(KEY_DEVICE_INSTALL_ID, generated).apply();
        return generated;
    }

    public static String getDeviceModelSummary() {
        String mfr = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String mdl = Build.MODEL == null ? "Android" : Build.MODEL.trim();
        String combined = mdl.toLowerCase(Locale.US).startsWith(mfr.toLowerCase(Locale.US))
                ? mdl
                : (mfr + " " + mdl).trim();
        return combined + " (Android " + Build.VERSION.RELEASE + ")";
    }

    private static SecretKey getOrCreateHardwareAesKey() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
        ks.load(null);
        if (ks.containsAlias(KEYSTORE_ALIAS)) {
            Key existing = ks.getKey(KEYSTORE_ALIAS, null);
            if (existing instanceof SecretKey) {
                return (SecretKey) existing;
            }
            ks.deleteEntry(KEYSTORE_ALIAS);
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    private static void deleteHardwareKeyQuietly() {
        try {
            KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(KEYSTORE_ALIAS)) {
                ks.deleteEntry(KEYSTORE_ALIAS);
            }
        } catch (GeneralSecurityException | IOException ignored) {
        }
    }

    private static String encryptStringHardware(String plaintext) throws GeneralSecurityException, IOException {
        SecretKey secretKey = getOrCreateHardwareAesKey();
        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, secretKey);
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        return "v1:"
                + Base64.encodeToString(iv, Base64.NO_WRAP)
                + ":"
                + Base64.encodeToString(ct, Base64.NO_WRAP);
    }

    private static String decryptStringHardware(String blob) throws GeneralSecurityException, IOException {
        if (blob == null || !blob.startsWith("v1:")) {
            throw new GeneralSecurityException("Invalid encrypted session format.");
        }
        String[] parts = blob.split(":", 3);
        if (parts.length != 3) {
            throw new GeneralSecurityException("Malformed encrypted session segments.");
        }
        byte[] iv = Base64.decode(parts[1], Base64.NO_WRAP);
        byte[] ct = Base64.decode(parts[2], Base64.NO_WRAP);

        SecretKey secretKey = getOrCreateHardwareAesKey();
        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] plainBytes = cipher.doFinal(ct);
        return new String(plainBytes, StandardCharsets.UTF_8);
    }

    public static synchronized boolean saveSession(Context ctx, StaffSession session) {
        if (session == null || session.sessionToken.isEmpty()) {
            return false;
        }
        try {
            JSONObject obj = new JSONObject();
            obj.put("staffId", session.staffId);
            obj.put("account", session.account);
            obj.put("fullName", session.fullName);
            obj.put("role", session.role);
            obj.put("activeEntity", session.activeEntity);
            obj.put("allowedEntitiesCsv", session.allowedEntitiesCsv);
            obj.put("sessionToken", session.sessionToken);
            obj.put("issuedAtIso", session.issuedAtIso);
            obj.put("offlineDemoMode", session.offlineDemoMode);

            String encrypted;
            try {
                encrypted = encryptStringHardware(obj.toString());
            } catch (GeneralSecurityException firstErr) {
                deleteHardwareKeyQuietly();
                encrypted = encryptStringHardware(obj.toString());
            }
            prefs(ctx).edit().putString(KEY_ENC_SESSION_BLOB, encrypted).apply();
            return true;
        } catch (JSONException | GeneralSecurityException | IOException e) {
            return false;
        }
    }

    public static synchronized StaffSession loadSession(Context ctx) {
        String blob = prefs(ctx).getString(KEY_ENC_SESSION_BLOB, "");
        if (blob == null || blob.isEmpty()) {
            return null;
        }
        try {
            String jsonStr = decryptStringHardware(blob);
            JSONObject obj = new JSONObject(jsonStr);
            String token = obj.optString("sessionToken", "");
            if (token.trim().isEmpty()) {
                return null;
            }
            return new StaffSession(
                    obj.optString("staffId", ""),
                    obj.optString("account", ""),
                    obj.optString("fullName", ""),
                    obj.optString("role", StaffConfig.ROLE_STAFF_TECH_CS),
                    obj.optString("activeEntity", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    obj.optString("allowedEntitiesCsv", LegalInfo.ENTITY_CODE_AN_NGUYEN),
                    token,
                    obj.optString("issuedAtIso", ""),
                    obj.optBoolean("offlineDemoMode", false)
            );
        } catch (JSONException | GeneralSecurityException | IOException e) {
            // Neu khoa AndroidKeyStore bi vo hieu hoa do doi khoa man hinh dien thoai, xoa sach de dang nhap lai an toan
            clearSessionAndPin(ctx);
            deleteHardwareKeyQuietly();
            return null;
        }
    }

    public static boolean hasActiveSession(Context ctx) {
        return loadSession(ctx) != null;
    }

    public static synchronized StaffSession updateActiveEntity(Context ctx, String entityCode) {
        StaffSession current = loadSession(ctx);
        if (current == null) {
            return null;
        }
        StaffSession updated = current.withActiveEntity(entityCode);
        saveSession(ctx, updated);
        return updated;
    }

    public static boolean isValidSixDigitPin(String pin) {
        if (pin == null || pin.length() != 6) {
            return false;
        }
        for (int i = 0; i < 6; i++) {
            char c = pin.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static byte[] derivePinHash(String pin, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS);
        try {
            SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return skf.generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    public static synchronized boolean setupQuickPin(Context ctx, String pin6) {
        if (!isValidSixDigitPin(pin6)) {
            return false;
        }
        try {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            byte[] hash = derivePinHash(pin6, salt);

            prefs(ctx).edit()
                    .putString(KEY_PIN_SALT_B64, Base64.encodeToString(salt, Base64.NO_WRAP))
                    .putString(KEY_PIN_HASH_B64, Base64.encodeToString(hash, Base64.NO_WRAP))
                    .putInt(KEY_PIN_FAIL_COUNT, 0)
                    .apply();
            markUnlockedNow(ctx);
            return true;
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    public static boolean hasQuickPin(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        String s = sp.getString(KEY_PIN_SALT_B64, "");
        String h = sp.getString(KEY_PIN_HASH_B64, "");
        return s != null && !s.isEmpty() && h != null && !h.isEmpty();
    }

    public static synchronized boolean verifyQuickPin(Context ctx, String candidatePin) {
        if (!isValidSixDigitPin(candidatePin) || !hasQuickPin(ctx)) {
            return false;
        }
        SharedPreferences sp = prefs(ctx);
        try {
            byte[] salt = Base64.decode(sp.getString(KEY_PIN_SALT_B64, ""), Base64.NO_WRAP);
            byte[] expected = Base64.decode(sp.getString(KEY_PIN_HASH_B64, ""), Base64.NO_WRAP);
            byte[] actual = derivePinHash(candidatePin, salt);

            int diff = expected.length ^ actual.length;
            int minLen = Math.min(expected.length, actual.length);
            for (int i = 0; i < minLen; i++) {
                diff |= (expected[i] ^ actual[i]);
            }
            if (diff == 0) {
                sp.edit().putInt(KEY_PIN_FAIL_COUNT, 0).apply();
                markUnlockedNow(ctx);
                return true;
            }
        } catch (GeneralSecurityException | IllegalArgumentException ignored) {
        }

        int fails = sp.getInt(KEY_PIN_FAIL_COUNT, 0) + 1;
        if (fails >= MAX_PIN_ATTEMPTS) {
            clearSessionAndPin(ctx);
        } else {
            sp.edit().putInt(KEY_PIN_FAIL_COUNT, fails).apply();
        }
        return false;
    }

    public static int getFailedPinAttempts(Context ctx) {
        return prefs(ctx).getInt(KEY_PIN_FAIL_COUNT, 0);
    }

    public static int getRemainingPinAttempts(Context ctx) {
        int rem = MAX_PIN_ATTEMPTS - getFailedPinAttempts(ctx);
        return Math.max(0, rem);
    }

    public static boolean isBiometricEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_BIOMETRIC_ENABLED, false);
    }

    public static void setBiometricEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply();
    }

    public static boolean isInternalTestModeAllowed(Context ctx) {
        return prefs(ctx).getBoolean(KEY_ALLOW_TEST_MODE, true);
    }

    public static void setInternalTestModeAllowed(Context ctx, boolean allowed) {
        prefs(ctx).edit().putBoolean(KEY_ALLOW_TEST_MODE, allowed).apply();
    }

    public static void markUnlockedNow(Context ctx) {
        sUnlockedInMemory = true;
        sLastBackgroundElapsedMs = 0L;
        prefs(ctx).edit().putInt(KEY_PIN_FAIL_COUNT, 0).apply();
    }

    public static void markAppBackgroundedNow(Context ctx) {
        if (sUnlockedInMemory) {
            sLastBackgroundElapsedMs = SystemClock.elapsedRealtime();
        }
    }

    public static void lockImmediately(Context ctx) {
        sUnlockedInMemory = false;
        sLastBackgroundElapsedMs = 0L;
    }

    public static boolean isUnlockRequired(Context ctx) {
        if (!hasActiveSession(ctx)) {
            return true;
        }
        if (!hasQuickPin(ctx)) {
            return true;
        }
        if (!sUnlockedInMemory) {
            return true;
        }
        if (sLastBackgroundElapsedMs > 0L) {
            long elapsed = SystemClock.elapsedRealtime() - sLastBackgroundElapsedMs;
            if (elapsed >= DEFAULT_AUTO_LOCK_TIMEOUT_MS) {
                sUnlockedInMemory = false;
                return true;
            }
        }
        return false;
    }

    public static synchronized void clearSessionAndPin(Context ctx) {
        sUnlockedInMemory = false;
        sLastBackgroundElapsedMs = 0L;
        prefs(ctx).edit()
                .remove(KEY_ENC_SESSION_BLOB)
                .remove(KEY_PIN_SALT_B64)
                .remove(KEY_PIN_HASH_B64)
                .remove(KEY_PIN_FAIL_COUNT)
                .remove(KEY_BIOMETRIC_ENABLED)
                .apply();
    }
}
