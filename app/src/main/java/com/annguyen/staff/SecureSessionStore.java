package com.annguyen.staff;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Kho ma hoa phan cung AndroidKeyStore (AES-256-GCM) bao ve Phien Kep v1.5.0 (Build 9):
 * - Luu dong thoi sessionToken di dong (stf_*) va portalSessionToken (ANMSESS1.* han 01 gio).
 * - Ho tro du 6 vai tro RBAC tren WebScript v8.6 / v8.6.5 / v8.7.0 va tuong thich nguoc v1.0 - v1.4.
 * - Khoa PIN 6 so bam SHA-256 co muoi + chong do PIN (khoa tam 60s sau 5 lan sai) + tu khoa nen sau 5 phut.
 */
public final class SecureSessionStore {

    public static final String ROLE_MANAGER_ADMIN = "MANAGER_ADMIN";
    public static final String ROLE_ACCOUNTANT    = "ACCOUNTANT";
    public static final String ROLE_STAFF_TECH_CS = "STAFF_TECH_CS";

    public static final String PORTAL_ROLE_ROOT_ADMIN = "ROOT_ADMIN";
    public static final String PORTAL_ROLE_ADMIN      = "ADMIN";
    public static final String PORTAL_ROLE_ACCOUNTANT = "ACCOUNTANT";
    public static final String PORTAL_ROLE_CSKH       = "CSKH";
    public static final String PORTAL_ROLE_TECHNICIAN = "TECHNICIAN";
    public static final String PORTAL_ROLE_VIEWER     = "VIEWER";

    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS_AES256 = "annguyen_staff_session_aes256_v1";
    private static final String PREFS_FILE       = "annguyen_staff_secure_vault_v1";

    private static final String KEY_ENC_SESSION     = "enc_session_blob";
    private static final String KEY_PIN_SALT        = "pin_salt_b64";
    private static final String KEY_PIN_HASH        = "pin_hash_hex";
    private static final String KEY_PIN_FAILS       = "pin_fail_count";
    private static final String KEY_PIN_LOCK_UNTIL  = "pin_lock_until_ms";
    private static final String KEY_BIOMETRIC_ON    = "biometric_enabled";
    private static final String KEY_LAST_BG_MS      = "last_background_ms";
    private static final String KEY_UNLOCKED_ONCE   = "unlocked_in_runtime";
    private static final String KEY_FALLBACK_DEV_ID = "fallback_device_uuid";

    private static final long BACKGROUND_RELOCK_TIMEOUT_MS = 5L * 60L * 1000L; // 5 phut
    private static final int MAX_PIN_ATTEMPTS = 5;
    private static final long PIN_LOCKOUT_DURATION_MS = 60_000L;

    private static volatile boolean runtimeUnlocked = false;

    private SecureSessionStore() {
    }

    public static final class StaffSession {
        public final String staffId;
        public final String account;
        public final String fullName;
        public final String role;
        public final String activeEntity;
        public final String allowedEntities;
        public final String sessionToken;
        public final String issuedAt;
        public final boolean offlineDemoMode;
        public final String portalRole;
        public final String portalSessionToken;
        public final long portalSessionExpiresAtMs;
        public final String department;
        public final String deviceRecordId;

        public StaffSession(
                String staffId,
                String account,
                String fullName,
                String role,
                String activeEntity,
                String allowedEntities,
                String sessionToken,
                String issuedAt,
                boolean offlineDemoMode) {
            this(
                    staffId,
                    account,
                    fullName,
                    role,
                    activeEntity,
                    allowedEntities,
                    sessionToken,
                    issuedAt,
                    offlineDemoMode,
                    inferPortalRoleFromGroup(role),
                    "",
                    0L,
                    "",
                    ""
            );
        }

        public StaffSession(
                String staffId,
                String account,
                String fullName,
                String role,
                String activeEntity,
                String allowedEntities,
                String sessionToken,
                String issuedAt,
                boolean offlineDemoMode,
                String portalRole,
                String portalSessionToken,
                long portalSessionExpiresAtMs,
                String department,
                String deviceRecordId) {
            this.staffId = safeTrim(staffId);
            this.account = safeTrim(account).toLowerCase(Locale.US);
            this.fullName = safeTrim(fullName);
            this.role = normalizeMobileRoleGroup(role, portalRole);
            this.activeEntity = StaffConfig.normalizeEntityCode(activeEntity);
            String allow = safeTrim(allowedEntities);
            this.allowedEntities = allow.isEmpty() ? StaffConfig.ENTITY_BOTH : allow;
            this.sessionToken = safeTrim(sessionToken);
            this.issuedAt = safeTrim(issuedAt);
            this.offlineDemoMode = offlineDemoMode;
            String pRole = safeTrim(portalRole).toUpperCase(Locale.US);
            this.portalRole = pRole.isEmpty() ? inferPortalRoleFromGroup(this.role) : pRole;
            this.portalSessionToken = safeTrim(portalSessionToken);
            this.portalSessionExpiresAtMs = Math.max(0L, portalSessionExpiresAtMs);
            this.department = safeTrim(department);
            this.deviceRecordId = safeTrim(deviceRecordId);
        }

        private static String inferPortalRoleFromGroup(String mobRole) {
            String r = safeTrim(mobRole).toUpperCase(Locale.US);
            if (ROLE_MANAGER_ADMIN.equals(r) || PORTAL_ROLE_ROOT_ADMIN.equals(r) || PORTAL_ROLE_ADMIN.equals(r)) {
                return PORTAL_ROLE_ADMIN;
            }
            if (ROLE_ACCOUNTANT.equals(r)) {
                return PORTAL_ROLE_ACCOUNTANT;
            }
            return PORTAL_ROLE_CSKH;
        }

        private static String normalizeMobileRoleGroup(String mobRole, String pRole) {
            String pr = safeTrim(pRole).toUpperCase(Locale.US);
            if (PORTAL_ROLE_ROOT_ADMIN.equals(pr) || PORTAL_ROLE_ADMIN.equals(pr)) {
                return ROLE_MANAGER_ADMIN;
            }
            if (PORTAL_ROLE_ACCOUNTANT.equals(pr)) {
                return ROLE_ACCOUNTANT;
            }
            String mr = safeTrim(mobRole).toUpperCase(Locale.US);
            if (ROLE_MANAGER_ADMIN.equals(mr) || ROLE_ACCOUNTANT.equals(mr) || ROLE_STAFF_TECH_CS.equals(mr)) {
                return mr;
            }
            return ROLE_STAFF_TECH_CS;
        }

        public boolean isRootAdmin() {
            return PORTAL_ROLE_ROOT_ADMIN.equalsIgnoreCase(portalRole)
                    || "info@annguyenmed.vn".equalsIgnoreCase(account);
        }

        public boolean isManager() {
            return ROLE_MANAGER_ADMIN.equalsIgnoreCase(role)
                    || PORTAL_ROLE_ROOT_ADMIN.equalsIgnoreCase(portalRole)
                    || PORTAL_ROLE_ADMIN.equalsIgnoreCase(portalRole);
        }

        public boolean isAccountant() {
            return ROLE_ACCOUNTANT.equalsIgnoreCase(role)
                    || PORTAL_ROLE_ACCOUNTANT.equalsIgnoreCase(portalRole);
        }

        public boolean isTechCs() {
            return ROLE_STAFF_TECH_CS.equalsIgnoreCase(role)
                    || PORTAL_ROLE_CSKH.equalsIgnoreCase(portalRole)
                    || PORTAL_ROLE_TECHNICIAN.equalsIgnoreCase(portalRole);
        }

        public boolean isFieldTechnicianOnly() {
            return PORTAL_ROLE_TECHNICIAN.equalsIgnoreCase(portalRole);
        }

        public boolean isViewerOnly() {
            return PORTAL_ROLE_VIEWER.equalsIgnoreCase(portalRole);
        }

        public boolean canAccountingAndEinvoice() {
            return isManager() || isAccountant();
        }

        public boolean canManageHr() {
            return isManager();
        }

        public boolean canManageDossiers() {
            return !isFieldTechnicianOnly() && !isViewerOnly();
        }

        public boolean canAccessEntity(String entityCode) {
            String norm = StaffConfig.normalizeEntityCode(entityCode);
            String up = allowedEntities.toUpperCase(Locale.US);
            return up.contains("BOTH") || up.contains(norm);
        }

        public boolean hasValidPortalToken1H() {
            if (portalSessionToken.isEmpty()) {
                return false;
            }
            if (portalSessionExpiresAtMs <= 0L) {
                return true;
            }
            return (System.currentTimeMillis() + 15_000L) < portalSessionExpiresAtMs;
        }

        public long getRemainingPortalSeconds() {
            if (portalSessionExpiresAtMs <= 0L) {
                return 0L;
            }
            long diff = portalSessionExpiresAtMs - System.currentTimeMillis();
            return diff > 0L ? (diff / 1000L) : 0L;
        }

        public String getEffectiveRpcToken() {
            if (hasValidPortalToken1H()) {
                return portalSessionToken;
            }
            return !sessionToken.isEmpty() ? sessionToken : portalSessionToken;
        }

        public String getLocalizedRoleBadge(boolean isEn) {
            if (isRootAdmin()) {
                return isEn ? "Executive Root Admin" : "Giám đốc / Quản trị gốc";
            }
            if (PORTAL_ROLE_ADMIN.equalsIgnoreCase(portalRole)) {
                return isEn ? "Manager / Sub-Admin" : "Quản lý / Quản trị phụ";
            }
            if (PORTAL_ROLE_ACCOUNTANT.equalsIgnoreCase(portalRole)) {
                return isEn ? "Accountant & E-Invoice" : "Kế toán & Hóa đơn";
            }
            if (PORTAL_ROLE_TECHNICIAN.equalsIgnoreCase(portalRole)) {
                return isEn ? "Field Biomedical Tech" : "Kỹ thuật viên Hiện trường";
            }
            if (PORTAL_ROLE_VIEWER.equalsIgnoreCase(portalRole)) {
                return isEn ? "Internal Read-Only" : "Tra cứu Nội bộ (Chỉ xem)";
            }
            return isEn ? "Sales & Customer Support" : "Kinh doanh & CSKH";
        }

        public String getRoleBadge(boolean isEn) {
            return getLocalizedRoleBadge(isEn);
        }

        public String toWebViewBridgeJson(Context ctx) {
            JSONObject obj = new JSONObject();
            try {
                obj.put("staffId", staffId);
                obj.put("account", account);
                obj.put("email", account);
                obj.put("fullName", fullName);
                obj.put("role", portalRole);
                obj.put("mobileRoleGroup", role);
                obj.put("activeEntity", activeEntity);
                obj.put("sessionToken", hasValidPortalToken1H() ? portalSessionToken : getEffectiveRpcToken());
                obj.put("mobileSessionToken", sessionToken);
                obj.put("sessionExpiresAtMs", portalSessionExpiresAtMs);
                obj.put("deviceId", getOrCreateDeviceId(ctx));
                obj.put("appVersion", StaffConfig.APP_SEMVER);
                obj.put("versionCode", StaffConfig.APP_VERSION_CODE);
            } catch (JSONException ignored) {
            }
            return obj.toString();
        }

        JSONObject toJson() throws JSONException {
            JSONObject j = new JSONObject();
            j.put("staffId", staffId);
            j.put("account", account);
            j.put("fullName", fullName);
            j.put("role", role);
            j.put("activeEntity", activeEntity);
            j.put("allowedEntities", allowedEntities);
            j.put("sessionToken", sessionToken);
            j.put("issuedAt", issuedAt);
            j.put("offlineDemoMode", offlineDemoMode);
            j.put("portalRole", portalRole);
            j.put("portalSessionToken", portalSessionToken);
            j.put("portalSessionExpiresAtMs", portalSessionExpiresAtMs);
            j.put("department", department);
            j.put("deviceRecordId", deviceRecordId);
            return j;
        }

        static StaffSession fromJson(JSONObject j) {
            if (j == null) {
                return null;
            }
            return new StaffSession(
                    j.optString("staffId", ""),
                    j.optString("account", ""),
                    j.optString("fullName", ""),
                    j.optString("role", ROLE_STAFF_TECH_CS),
                    j.optString("activeEntity", StaffConfig.ENTITY_AN_NGUYEN),
                    j.optString("allowedEntities", StaffConfig.ENTITY_BOTH),
                    j.optString("sessionToken", ""),
                    j.optString("issuedAt", ""),
                    j.optBoolean("offlineDemoMode", false),
                    j.optString("portalRole", ""),
                    j.optString("portalSessionToken", ""),
                    j.optLong("portalSessionExpiresAtMs", 0L),
                    j.optString("department", ""),
                    j.optString("deviceRecordId", "")
            );
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE);
    }

    public static void saveSession(Context ctx, StaffSession session) {
        if (ctx == null || session == null) {
            return;
        }
        try {
            String plainJson = session.toJson().toString();
            String sealed = encryptAesGcm(plainJson);
            prefs(ctx).edit()
                    .putString(KEY_ENC_SESSION, sealed)
                    .putLong(KEY_LAST_BG_MS, 0L)
                    .apply();
            runtimeUnlocked = true;
        } catch (JSONException | GeneralSecurityException ignored) {
        }
    }

    public static StaffSession loadSession(Context ctx) {
        if (ctx == null) {
            return null;
        }
        String blob = prefs(ctx).getString(KEY_ENC_SESSION, "");
        if (blob == null || blob.trim().isEmpty()) {
            return null;
        }
        try {
            String plain = decryptAesGcm(blob);
            StaffSession s = StaffSession.fromJson(new JSONObject(plain));
            if (s == null || s.account.isEmpty() || (s.sessionToken.isEmpty() && s.portalSessionToken.isEmpty())) {
                return null;
            }
            return s;
        } catch (JSONException | GeneralSecurityException | RuntimeException ex) {
            return null;
        }
    }

    public static boolean hasActiveSession(Context ctx) {
        return loadSession(ctx) != null;
    }

    public static StaffSession updateActiveEntity(Context ctx, String newEntity) {
        StaffSession cur = loadSession(ctx);
        if (cur == null) {
            return null;
        }
        String norm = StaffConfig.normalizeEntityCode(newEntity);
        if (!cur.canAccessEntity(norm)) {
            return cur;
        }
        StaffSession updated = new StaffSession(
                cur.staffId,
                cur.account,
                cur.fullName,
                cur.role,
                norm,
                cur.allowedEntities,
                cur.sessionToken,
                cur.issuedAt,
                cur.offlineDemoMode,
                cur.portalRole,
                cur.portalSessionToken,
                cur.portalSessionExpiresAtMs,
                cur.department,
                cur.deviceRecordId
        );
        saveSession(ctx, updated);
        return updated;
    }

    // Legacy v1.0 - v1.4 compatibility aliases
    public static String getOrCreateDeviceInstallId(Context ctx) {
        return getOrCreateDeviceId(ctx);
    }

    public static boolean hasQuickPin(Context ctx) {
        return hasPinConfigured(ctx);
    }

    public static boolean isValidSixDigitPin(String pin) {
        return pin != null && pin.trim().matches("\\d{6}");
    }

    public static boolean setupQuickPin(Context ctx, String pin6) {
        if (!isValidSixDigitPin(pin6)) {
            return false;
        }
        savePin(ctx, pin6.trim());
        return true;
    }

    public static boolean verifyQuickPin(Context ctx, String pin6) {
        return verifyPin(ctx, pin6);
    }

    public static int getRemainingPinAttempts(Context ctx) {
        if (ctx == null) {
            return 0;
        }
        int fails = prefs(ctx).getInt(KEY_PIN_FAILS, 0);
        return Math.max(0, MAX_PIN_ATTEMPTS - fails);
    }

    public static void updatePortalSessionToken(Context ctx, String newPortalToken, long newExpiresAtMs) {
        StaffSession cur = loadSession(ctx);
        if (cur == null || newPortalToken == null || newPortalToken.trim().isEmpty()) {
            return;
        }
        StaffSession updated = new StaffSession(
                cur.staffId,
                cur.account,
                cur.fullName,
                cur.role,
                cur.activeEntity,
                cur.allowedEntities,
                cur.sessionToken,
                cur.issuedAt,
                cur.offlineDemoMode,
                cur.portalRole,
                newPortalToken.trim(),
                newExpiresAtMs,
                cur.department,
                cur.deviceRecordId
        );
        saveSession(ctx, updated);
    }

    public static void clearSessionOnly(Context ctx) {
        runtimeUnlocked = false;
        if (ctx == null) {
            return;
        }
        prefs(ctx).edit()
                .remove(KEY_ENC_SESSION)
                .remove(KEY_LAST_BG_MS)
                .remove(KEY_UNLOCKED_ONCE)
                .apply();
    }

    public static void clearSessionAndPin(Context ctx) {
        runtimeUnlocked = false;
        if (ctx == null) {
            return;
        }
        prefs(ctx).edit()
                .remove(KEY_ENC_SESSION)
                .remove(KEY_PIN_SALT)
                .remove(KEY_PIN_HASH)
                .remove(KEY_PIN_FAILS)
                .remove(KEY_PIN_LOCK_UNTIL)
                .remove(KEY_BIOMETRIC_ON)
                .remove(KEY_LAST_BG_MS)
                .remove(KEY_UNLOCKED_ONCE)
                .apply();
    }

    public static void clearAll(Context ctx) {
        clearSessionAndPin(ctx);
    }

    // =========================================================================
    // MA PIN NOI BO 6 SO & TU KHOA NEN SAU 5 PHUT
    // =========================================================================

    public static boolean hasPinConfigured(Context ctx) {
        if (ctx == null) {
            return false;
        }
        String hash = prefs(ctx).getString(KEY_PIN_HASH, "");
        return hash != null && hash.length() == 64;
    }

    public static void savePin(Context ctx, String pin6Digits) {
        if (ctx == null || pin6Digits == null) {
            return;
        }
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        String saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP);
        String hashHex = computePinHashHex(saltB64, pin6Digits.trim());
        prefs(ctx).edit()
                .putString(KEY_PIN_SALT, saltB64)
                .putString(KEY_PIN_HASH, hashHex)
                .putInt(KEY_PIN_FAILS, 0)
                .putLong(KEY_PIN_LOCK_UNTIL, 0L)
                .apply();
    }

    public static long getPinLockoutRemainingSeconds(Context ctx) {
        if (ctx == null) {
            return 0L;
        }
        long until = prefs(ctx).getLong(KEY_PIN_LOCK_UNTIL, 0L);
        long diff = until - System.currentTimeMillis();
        return diff > 0L ? ((diff + 999L) / 1000L) : 0L;
    }

    public static boolean verifyPin(Context ctx, String candidate) {
        if (ctx == null || candidate == null || getPinLockoutRemainingSeconds(ctx) > 0L) {
            return false;
        }
        SharedPreferences sp = prefs(ctx);
        String saltB64 = sp.getString(KEY_PIN_SALT, "");
        String expected = sp.getString(KEY_PIN_HASH, "");
        if (saltB64 == null || expected == null || expected.isEmpty()) {
            return false;
        }
        String calc = computePinHashHex(saltB64, candidate.trim());
        if (constantTimeEquals(calc, expected)) {
            sp.edit().putInt(KEY_PIN_FAILS, 0).putLong(KEY_PIN_LOCK_UNTIL, 0L).apply();
            markUnlockedNow(ctx);
            return true;
        }
        int fails = sp.getInt(KEY_PIN_FAILS, 0) + 1;
        SharedPreferences.Editor ed = sp.edit().putInt(KEY_PIN_FAILS, fails);
        if (fails >= MAX_PIN_ATTEMPTS) {
            ed.putLong(KEY_PIN_LOCK_UNTIL, System.currentTimeMillis() + PIN_LOCKOUT_DURATION_MS);
            ed.putInt(KEY_PIN_FAILS, 0);
        }
        ed.apply();
        return false;
    }

    public static boolean isBiometricEnabled(Context ctx) {
        return ctx != null && prefs(ctx).getBoolean(KEY_BIOMETRIC_ON, true);
    }

    public static void setBiometricEnabled(Context ctx, boolean enabled) {
        if (ctx != null) {
            prefs(ctx).edit().putBoolean(KEY_BIOMETRIC_ON, enabled).apply();
        }
    }

    public static void markAppBackgroundedNow(Context ctx) {
        if (ctx != null) {
            prefs(ctx).edit().putLong(KEY_LAST_BG_MS, System.currentTimeMillis()).apply();
        }
    }

    public static void markUnlockedNow(Context ctx) {
        runtimeUnlocked = true;
        if (ctx != null) {
            prefs(ctx).edit()
                    .putLong(KEY_LAST_BG_MS, 0L)
                    .putBoolean(KEY_UNLOCKED_ONCE, true)
                    .apply();
        }
    }

    public static boolean isUnlockRequired(Context ctx) {
        StaffSession s = loadSession(ctx);
        if (s == null) {
            return true;
        }
        if (!hasPinConfigured(ctx)) {
            return false;
        }
        if (!runtimeUnlocked) {
            return true;
        }
        long lastBg = prefs(ctx).getLong(KEY_LAST_BG_MS, 0L);
        if (lastBg > 0L && (System.currentTimeMillis() - lastBg) > BACKGROUND_RELOCK_TIMEOUT_MS) {
            runtimeUnlocked = false;
            return true;
        }
        return false;
    }

    // =========================================================================
    // DINH DANH THIET BI AN TOAN (0 DUNG IMEI / SERIAL PHAN CUNG NHAY CAM)
    // =========================================================================

    public static String getOrCreateDeviceId(Context ctx) {
        if (ctx == null) {
            return "ANDROID_STAFF";
        }
        try {
            String aid = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (aid != null && aid.trim().length() >= 8 && !"9774d56d682e549c".equalsIgnoreCase(aid.trim())) {
                return "AND-" + aid.trim().toUpperCase(Locale.US);
            }
        } catch (RuntimeException ignored) {
        }
        SharedPreferences sp = prefs(ctx);
        String saved = sp.getString(KEY_FALLBACK_DEV_ID, "");
        if (saved == null || saved.isEmpty()) {
            saved = "AND-" + UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase(Locale.US);
            sp.edit().putString(KEY_FALLBACK_DEV_ID, saved).apply();
        }
        return saved;
    }

    public static String getDeviceModelLabel() {
        String man = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String mod = Build.MODEL == null ? "Android" : Build.MODEL.trim();
        if (mod.toLowerCase(Locale.US).startsWith(man.toLowerCase(Locale.US))) {
            return mod;
        }
        return (man + " " + mod).trim();
    }

    // =========================================================================
    // ANDROID KEYSTORE AES-256-GCM
    // =========================================================================

    private static SecretKey getOrCreateHardwareAesKey() throws GeneralSecurityException {
        try {
            KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS_AES256)) {
                KeyStore.Entry entry = ks.getEntry(KEY_ALIAS_AES256, null);
                if (entry instanceof KeyStore.SecretKeyEntry) {
                    return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
                }
            }
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    KEY_ALIAS_AES256,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build();
            kg.init(spec);
            return kg.generateKey();
        } catch (Exception ex) {
            throw new GeneralSecurityException("KeyStore AES-256 error: " + ex.getMessage(), ex);
        }
    }

    private static String encryptAesGcm(String plaintext) throws GeneralSecurityException {
        SecretKey key = getOrCreateHardwareAesKey();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(iv, Base64.NO_WRAP) + "." + Base64.encodeToString(ct, Base64.NO_WRAP);
    }

    private static String decryptAesGcm(String blob) throws GeneralSecurityException {
        int dot = blob.indexOf('.');
        if (dot <= 0) {
            throw new GeneralSecurityException("Malformed encrypted session.");
        }
        byte[] iv = Base64.decode(blob.substring(0, dot), Base64.NO_WRAP);
        byte[] ct = Base64.decode(blob.substring(dot + 1), Base64.NO_WRAP);
        SecretKey key = getOrCreateHardwareAesKey();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] pt = cipher.doFinal(ct);
        return new String(pt, StandardCharsets.UTF_8);
    }

    private static String computePinHashHex(String saltB64, String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(("ANM_STAFF_PIN_V1|" + saltB64 + "|" + pin).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : dig) {
                int v = b & 0xFF;
                if (v < 16) {
                    sb.append('0');
                }
                sb.append(Integer.toHexString(v));
            }
            return sb.toString().toUpperCase(Locale.US);
        } catch (Exception ex) {
            return "";
        }
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }
}
