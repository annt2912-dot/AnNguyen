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
import java.text.Normalizer;
import java.util.Locale;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;

/**
 * Kho luu phien lam viec ma hoa phan cung AndroidKeyStore (AES-256-GCM) — Nang cap Giai doan 2 (v1.4.0):
 * - Luu Ma PIN 6 so (PBKDF2WithHmacSHA256 - 12.000 vong + Salt 16 byte) va cau hinh Van tay RIENG THEO TUNG USER.
 * - Khi User bam Dang xuat (signOutKeepUserPin): chi xoa phien dang nhap hien tai, GIU NGUYEN Ma PIN 6 so
 *   cua User do tren thiet bi de lan dang nhap sau vao thang Ban lam viec ma khong phai tao lai PIN.
 * - Tu dong di tru (migrate) Ma PIN toan cuc tu cac ban v1.0 - v1.3 sang dung tai khoan dang dang nhap.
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
    private static final String KEY_ACTIVE_ACCOUNT = "active_session_account_v14";
    private static final String KEY_LAST_SIGNED_IN_ACCOUNT = "last_signed_in_account_v14";

    // Cac khoa PIN toan cuc cu (v1.0 - v1.3) — chi dung de tu dong chuyen sang khoa rieng theo User
    private static final String LEGACY_KEY_PIN_SALT_B64 = "pin_salt_b64";
    private static final String LEGACY_KEY_PIN_HASH_B64 = "pin_hash_b64";
    private static final String LEGACY_KEY_PIN_FAIL_COUNT = "pin_fail_count";
    private static final String LEGACY_KEY_BIOMETRIC_ENABLED = "biometric_enabled";

    // Tien to khoa PIN & Van tay rieng theo tung User (bam SHA-256 dinh danh tai khoan)
    private static final String PREFIX_USER_PIN_SALT = "u14_pin_salt_";
    private static final String PREFIX_USER_PIN_HASH = "u14_pin_hash_";
    private static final String PREFIX_USER_PIN_FAIL = "u14_pin_fail_";
    private static final String PREFIX_USER_BIO_ENABLED = "u14_bio_en_";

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

    public static String normalizeAccountId(String rawAccount) {
        if (rawAccount == null) {
            return "";
        }
        String cleaned = rawAccount
                .replace("\u200B", "")
                .replace("\u200C", "")
                .replace("\u200D", "")
                .replace("\uFEFF", "")
                .trim();
        if (cleaned.isEmpty()) {
            return "";
        }
        return Normalizer.normalize(cleaned, Normalizer.Form.NFC).toLowerCase(Locale.US);
    }

    private static String buildUserPinKeySuffix(String rawAccount) {
        String norm = normalizeAccountId(rawAccount);
        if (norm.isEmpty()) {
            return "";
        }
        String digest = StaffConfig.sha256HexUpper(
                ("ANM-STAFF-USER-PIN-V14|" + norm).getBytes(StandardCharsets.UTF_8)
        );
        return digest.length() >= 24 ? digest.substring(0, 24) : digest;
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_VAULT, Context.MODE_PRIVATE);
    }

    private static synchronized void migrateLegacyGlobalPinIfNeeded(Context ctx, String rawAccount) {
        String suffix = buildUserPinKeySuffix(rawAccount);
        if (suffix.isEmpty()) {
            return;
        }
        SharedPreferences sp = prefs(ctx);
        String legacySalt = sp.getString(LEGACY_KEY_PIN_SALT_B64, "");
        String legacyHash = sp.getString(LEGACY_KEY_PIN_HASH_B64, "");
        if (legacySalt == null || legacySalt.isEmpty() || legacyHash == null || legacyHash.isEmpty()) {
            return;
        }
        String userSaltKey = PREFIX_USER_PIN_SALT + suffix;
        String userHashKey = PREFIX_USER_PIN_HASH + suffix;
        SharedPreferences.Editor ed = sp.edit();
        if (sp.getString(userSaltKey, "").isEmpty() || sp.getString(userHashKey, "").isEmpty()) {
            boolean legacyBio = sp.getBoolean(LEGACY_KEY_BIOMETRIC_ENABLED, false);
            ed.putString(userSaltKey, legacySalt);
            ed.putString(userHashKey, legacyHash);
            ed.putInt(PREFIX_USER_PIN_FAIL + suffix, 0);
            ed.putBoolean(PREFIX_USER_BIO_ENABLED + suffix, legacyBio);
        }
        ed.remove(LEGACY_KEY_PIN_SALT_B64)
                .remove(LEGACY_KEY_PIN_HASH_B64)
                .remove(LEGACY_KEY_PIN_FAIL_COUNT)
                .remove(LEGACY_KEY_BIOMETRIC_ENABLED)
                .apply();
    }

    private static String resolveActiveAccount(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        String cachedAcc = normalizeAccountId(sp.getString(KEY_ACTIVE_ACCOUNT, ""));
        if (!cachedAcc.isEmpty()) {
            return cachedAcc;
        }
        StaffSession sess = loadSession(ctx);
        return sess != null ? normalizeAccountId(sess.account) : "";
    }

    public static String getLastSignedInAccount(Context ctx) {
        return safeTrim(prefs(ctx).getString(KEY_LAST_SIGNED_IN_ACCOUNT, ""));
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
            String normAcc = normalizeAccountId(session.account);
            migrateLegacyGlobalPinIfNeeded(ctx, normAcc);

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
            prefs(ctx).edit()
                    .putString(KEY_ENC_SESSION_BLOB, encrypted)
                    .putString(KEY_ACTIVE_ACCOUNT, normAcc)
                    .putString(KEY_LAST_SIGNED_IN_ACCOUNT, session.account)
                    .apply();
            return true;
        } catch (JSONException | GeneralSecurityException | IOException e) {
            return false;
        }
    }

    public static synchronized StaffSession loadSession(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        String blob = sp.getString(KEY_ENC_SESSION_BLOB, "");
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
            StaffSession loaded = new StaffSession(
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
            String normAcc = normalizeAccountId(loaded.account);
            if (!normAcc.isEmpty()) {
                migrateLegacyGlobalPinIfNeeded(ctx, normAcc);
                if (!normAcc.equals(sp.getString(KEY_ACTIVE_ACCOUNT, ""))) {
                    sp.edit()
                            .putString(KEY_ACTIVE_ACCOUNT, normAcc)
                            .putString(KEY_LAST_SIGNED_IN_ACCOUNT, loaded.account)
                            .apply();
                }
            }
            return loaded;
        } catch (JSONException | GeneralSecurityException | IOException e) {
            // Neu khoa AndroidKeyStore bi vo hieu hoa do doi khoa man hinh dien thoai, chi xoa blob phien (giu nguyen PIN cua User)
            signOutKeepUserPin(ctx);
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
        return setupQuickPinForAccount(ctx, resolveActiveAccount(ctx), pin6);
    }

    public static synchronized boolean setupQuickPinForAccount(Context ctx, String rawAccount, String pin6) {
        String suffix = buildUserPinKeySuffix(rawAccount);
        if (suffix.isEmpty() || !isValidSixDigitPin(pin6)) {
            return false;
        }
        try {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            byte[] hash = derivePinHash(pin6, salt);

            prefs(ctx).edit()
                    .putString(PREFIX_USER_PIN_SALT + suffix, Base64.encodeToString(salt, Base64.NO_WRAP))
                    .putString(PREFIX_USER_PIN_HASH + suffix, Base64.encodeToString(hash, Base64.NO_WRAP))
                    .putInt(PREFIX_USER_PIN_FAIL + suffix, 0)
                    .remove(LEGACY_KEY_PIN_SALT_B64)
                    .remove(LEGACY_KEY_PIN_HASH_B64)
                    .remove(LEGACY_KEY_PIN_FAIL_COUNT)
                    .apply();
            markUnlockedNow(ctx);
            return true;
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    public static boolean hasQuickPin(Context ctx) {
        return hasQuickPinForAccount(ctx, resolveActiveAccount(ctx));
    }

    public static boolean hasQuickPinForAccount(Context ctx, String rawAccount) {
        String norm = normalizeAccountId(rawAccount);
        if (norm.isEmpty()) {
            return false;
        }
        migrateLegacyGlobalPinIfNeeded(ctx, norm);
        String suffix = buildUserPinKeySuffix(norm);
        SharedPreferences sp = prefs(ctx);
        String s = sp.getString(PREFIX_USER_PIN_SALT + suffix, "");
        String h = sp.getString(PREFIX_USER_PIN_HASH + suffix, "");
        return s != null && !s.isEmpty() && h != null && !h.isEmpty();
    }

    public static synchronized boolean verifyQuickPin(Context ctx, String candidatePin) {
        return verifyQuickPinForAccount(ctx, resolveActiveAccount(ctx), candidatePin, true);
    }

    public static synchronized boolean verifyQuickPinForAccount(
            Context ctx,
            String rawAccount,
            String candidatePin,
            boolean wipeOnMaxFailures) {
        String norm = normalizeAccountId(rawAccount);
        if (norm.isEmpty() || !isValidSixDigitPin(candidatePin) || !hasQuickPinForAccount(ctx, norm)) {
            return false;
        }
        String suffix = buildUserPinKeySuffix(norm);
        SharedPreferences sp = prefs(ctx);
        try {
            byte[] salt = Base64.decode(sp.getString(PREFIX_USER_PIN_SALT + suffix, ""), Base64.NO_WRAP);
            byte[] expected = Base64.decode(sp.getString(PREFIX_USER_PIN_HASH + suffix, ""), Base64.NO_WRAP);
            byte[] actual = derivePinHash(candidatePin, salt);

            int diff = expected.length ^ actual.length;
            int minLen = Math.min(expected.length, actual.length);
            for (int i = 0; i < minLen; i++) {
                diff |= (expected[i] ^ actual[i]);
            }
            if (diff == 0) {
                sp.edit().putInt(PREFIX_USER_PIN_FAIL + suffix, 0).apply();
                markUnlockedNow(ctx);
                return true;
            }
        } catch (GeneralSecurityException | IllegalArgumentException ignored) {
        }

        int fails = sp.getInt(PREFIX_USER_PIN_FAIL + suffix, 0) + 1;
        if (wipeOnMaxFailures && fails >= MAX_PIN_ATTEMPTS) {
            clearSessionAndPin(ctx);
        } else {
            sp.edit().putInt(PREFIX_USER_PIN_FAIL + suffix, fails).apply();
        }
        return false;
    }

    public static int getFailedPinAttempts(Context ctx) {
        String suffix = buildUserPinKeySuffix(resolveActiveAccount(ctx));
        if (suffix.isEmpty()) {
            return 0;
        }
        return prefs(ctx).getInt(PREFIX_USER_PIN_FAIL + suffix, 0);
    }

    public static int getRemainingPinAttempts(Context ctx) {
        int rem = MAX_PIN_ATTEMPTS - getFailedPinAttempts(ctx);
        return Math.max(0, rem);
    }

    public static boolean isBiometricEnabled(Context ctx) {
        return isBiometricEnabledForAccount(ctx, resolveActiveAccount(ctx));
    }

    public static boolean isBiometricEnabledForAccount(Context ctx, String rawAccount) {
        String norm = normalizeAccountId(rawAccount);
        if (norm.isEmpty()) {
            return false;
        }
        migrateLegacyGlobalPinIfNeeded(ctx, norm);
        String suffix = buildUserPinKeySuffix(norm);
        return prefs(ctx).getBoolean(PREFIX_USER_BIO_ENABLED + suffix, false);
    }

    public static void setBiometricEnabled(Context ctx, boolean enabled) {
        setBiometricEnabledForAccount(ctx, resolveActiveAccount(ctx), enabled);
    }

    public static void setBiometricEnabledForAccount(Context ctx, String rawAccount, boolean enabled) {
        String suffix = buildUserPinKeySuffix(rawAccount);
        if (suffix.isEmpty()) {
            return;
        }
        prefs(ctx).edit().putBoolean(PREFIX_USER_BIO_ENABLED + suffix, enabled).apply();
    }

    public static boolean isInternalTestModeAllowed(Context ctx) {
        return prefs(ctx).getBoolean(KEY_ALLOW_TEST_MODE, false);
    }

    public static void setInternalTestModeAllowed(Context ctx, boolean allowed) {
        prefs(ctx).edit().putBoolean(KEY_ALLOW_TEST_MODE, allowed).apply();
    }

    public static void markUnlockedNow(Context ctx) {
        sUnlockedInMemory = true;
        sLastBackgroundElapsedMs = 0L;
        String suffix = buildUserPinKeySuffix(resolveActiveAccount(ctx));
        if (!suffix.isEmpty()) {
            prefs(ctx).edit().putInt(PREFIX_USER_PIN_FAIL + suffix, 0).apply();
        }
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

    /**
     * Dang xuat thong thuong / Doi tai khoan nhan vien:
     * Chi xoa phien dang nhap hien tai va bo nho dem RAM; GIU NGUYEN Ma PIN 6 so & cai dat Van tay
     * da luu rieng cho User do de lan dang nhap sau khong can tao lai Ma PIN.
     */
    public static synchronized void signOutKeepUserPin(Context ctx) {
        sUnlockedInMemory = false;
        sLastBackgroundElapsedMs = 0L;
        RelayApiClient.invalidateAllWorkspaceCaches();
        prefs(ctx).edit()
                .remove(KEY_ENC_SESSION_BLOB)
                .remove(KEY_ACTIVE_ACCOUNT)
                .apply();
    }

    public static synchronized void clearUserPinForAccount(Context ctx, String rawAccount) {
        String suffix = buildUserPinKeySuffix(rawAccount);
        if (suffix.isEmpty()) {
            return;
        }
        prefs(ctx).edit()
                .remove(PREFIX_USER_PIN_SALT + suffix)
                .remove(PREFIX_USER_PIN_HASH + suffix)
                .remove(PREFIX_USER_PIN_FAIL + suffix)
                .remove(PREFIX_USER_BIO_ENABLED + suffix)
                .apply();
    }

    /**
     * Xoa ca phien dang nhap lan Ma PIN cua tai khoan hien tai (dung khi nhap sai PIN 5 lan,
     * thu hoi thiet bi tu xa SESSION_REVOKED hoac nguoi dung chu dong bam Quen Ma PIN de dat lai).
     */
    public static synchronized void clearSessionAndPin(Context ctx) {
        String activeAcc = resolveActiveAccount(ctx);
        sUnlockedInMemory = false;
        sLastBackgroundElapsedMs = 0L;
        RelayApiClient.invalidateAllWorkspaceCaches();
        if (!activeAcc.isEmpty()) {
            LocalSyncStore.getInstance(ctx).wipeAccountVault(ctx, activeAcc);
        }
        SharedPreferences.Editor ed = prefs(ctx).edit()
                .remove(KEY_ENC_SESSION_BLOB)
                .remove(KEY_ACTIVE_ACCOUNT)
                .remove(LEGACY_KEY_PIN_SALT_B64)
                .remove(LEGACY_KEY_PIN_HASH_B64)
                .remove(LEGACY_KEY_PIN_FAIL_COUNT)
                .remove(LEGACY_KEY_BIOMETRIC_ENABLED);
        if (!activeAcc.isEmpty()) {
            String suffix = buildUserPinKeySuffix(activeAcc);
            ed.remove(PREFIX_USER_PIN_SALT + suffix)
                    .remove(PREFIX_USER_PIN_HASH + suffix)
                    .remove(PREFIX_USER_PIN_FAIL + suffix)
                    .remove(PREFIX_USER_BIO_ENABLED + suffix);
        }
        ed.apply();
    }
}
