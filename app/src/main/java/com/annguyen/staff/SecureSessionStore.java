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
 * Kho luu tru phien dang nhap ma hoa phan cung AES-256-GCM trong AndroidKeyStore (v1.5.0).
 * - Tuong thich nguoc 100% voi du lieu phien da luu cua ban v1.3.0 / v1.4.0 (Build 6) khi cai de OTA.
 * - Ho tro luu song song Khoa phien kep:
 *     1) sessionToken       : Phien thiet bi di dong (stf_* hoac ANMSESS1.*)
 *     2) portalSessionToken : Phien Cổng Quản trị ky HMAC-SHA256 han 01 gio (ANMSESS1.*)
 * - Dong bo du 6 vai tro RBAC cua WebScript v8.6:
 *     ROOT_ADMIN, ADMIN, ACCOUNTANT, CSKH, TECHNICIAN, VIEWER.
 */
public final class SecureSessionStore {

    // 3 nhom vai tro di dong (giu nguyen hang so tuong thich v1.0 - v1.4)
    public static final String ROLE_STAFF_TECH_CS = "STAFF_TECH_CS";
    public static final String ROLE_ACCOUNTANT = "ACCOUNTANT";
    public static final String ROLE_MANAGER_ADMIN = "MANAGER_ADMIN";

    // 6 vai tro chi tiet RBAC tren WebScript v8.6 Unified Master
    public static final String PORTAL_ROLE_ROOT_ADMIN = "ROOT_ADMIN";
    public static final String PORTAL_ROLE_ADMIN = "ADMIN";
    public static final String PORTAL_ROLE_ACCOUNTANT = "ACCOUNTANT";
    public static final String PORTAL_ROLE_CSKH = "CSKH";
    public static final String PORTAL_ROLE_TECHNICIAN = "TECHNICIAN";
    public static final String PORTAL_ROLE_VIEWER = "VIEWER";

    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEYSTORE_ALIAS = "anm_staff_session_aes256_v1";
    private static final String AES_GCM_MODE = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;

    private static final String PREFS_VAULT = "anm_secure_session_vault_v1";
    private static final String PREF_ENC_SESSION_IV = "enc_session_iv_b64";
    private static final String PREF_ENC_SESSION_CT = "enc_session_ct_b64";
    private static final String PREF_PIN_SALT = "pin_salt_b64";
    private static final String PREF_PIN_HASH = "pin_hash_hex";
    private static final String PREF_PIN_FAIL_COUNT = "pin_fail_count";
    private static final String PREF_PIN_LOCK_UNTIL_MS = "pin_lock_until_ms";
    private static final String PREF_BIOMETRIC_ENABLED = "biometric_enabled";
    private static final String PREF_FALLBACK_DEVICE_ID = "fallback_device_uuid";

    private static final long AUTO_RELOCK_IDLE_MS = 5L * 60L * 1000L; // Tu khoa lai sau 5 phut an nen
    private static final int PIN_HASH_ITERATIONS = 8192;
    private static final int MAX_PIN_ATTEMPTS_BEFORE_COOLDOWN = 5;
    private static final long PIN_COOLDOWN_MS = 60L * 1000L;

    private static volatile boolean sUnlockedInMemory = false;
    private static volatile long sLastBackgroundedAtMs = 0L;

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

        // Mo rong cho WebScript v8.6 Unified Master
        public final String portalRole;
        public final String portalSessionToken;
        public final long portalSessionExpiresAtMs;
        public final String department;
        public final String deviceRecordId;

        /**
         * Constructor 9 tham so tuong thich nguoc voi cac lop v1.0.0 - v1.4.0.
         */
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
                    inferDefaultPortalRole(role, account),
                    (sessionToken != null && sessionToken.startsWith("ANMSESS1.")) ? sessionToken : "",
                    0L,
                    "",
                    ""
            );
        }

        /**
         * Constructor day du 14 tham so cho v1.5.0 / WebScript v8.6.
         */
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
            this.staffId = safeTrim(staffId, "STF-USER");
            this.account = safeTrim(account, "").toLowerCase(Locale.US);
            this.fullName = safeTrim(fullName, this.account);
            String normPortalRole = normalizePortalRole(portalRole, role, this.account);
            this.portalRole = normPortalRole;
            this.role = normalizeMobileRoleGroup(role, normPortalRole);
            this.activeEntity = StaffConfig.normalizeEntityCode(activeEntity);
            this.allowedEntities = safeTrim(allowedEntities, StaffConfig.ENTITY_BOTH).toUpperCase(Locale.US);
            this.sessionToken = safeTrim(sessionToken, "");
            this.issuedAt = safeTrim(issuedAt, "");
            this.offlineDemoMode = offlineDemoMode;
            String cleanPortalTok = safeTrim(portalSessionToken, "");
            if (cleanPortalTok.isEmpty() && this.sessionToken.startsWith("ANMSESS1.")) {
                cleanPortalTok = this.sessionToken;
            }
            this.portalSessionToken = cleanPortalTok;
            this.portalSessionExpiresAtMs = Math.max(0L, portalSessionExpiresAtMs);
            this.department = safeTrim(department, "");
            this.deviceRecordId = safeTrim(deviceRecordId, "");
        }

        public boolean isRootAdmin() {
            return PORTAL_ROLE_ROOT_ADMIN.equals(portalRole)
                    || "info@annguyenmed.vn".equalsIgnoreCase(account)
                    || "admin".equalsIgnoreCase(account);
        }

        public boolean isManager() {
            return ROLE_MANAGER_ADMIN.equals(role)
                    || PORTAL_ROLE_ROOT_ADMIN.equals(portalRole)
                    || PORTAL_ROLE_ADMIN.equals(portalRole);
        }

        public boolean isAccountant() {
            return ROLE_ACCOUNTANT.equals(role)
                    || PORTAL_ROLE_ACCOUNTANT.equals(portalRole);
        }

        public boolean isCsTech() {
            return ROLE_STAFF_TECH_CS.equals(role);
        }

        public boolean isFieldTechnicianOnly() {
            return PORTAL_ROLE_TECHNICIAN.equals(portalRole);
        }

        public boolean canIssueLicense() {
            return isManager();
        }

        public boolean canAccountingAndEinvoice() {
            return isManager() || isAccountant();
        }

        public boolean canManageDossiers() {
            return isManager() || isAccountant() || PORTAL_ROLE_CSKH.equals(portalRole);
        }

        public boolean canManageHr() {
            return isManager();
        }

        public boolean canAccessEntity(String entityCode) {
            String target = StaffConfig.normalizeEntityCode(entityCode);
            return allowedEntities.contains(target) || allowedEntities.contains("BOTH");
        }

        public boolean hasValidPortalToken1H() {
            if (portalSessionToken == null || !portalSessionToken.startsWith("ANMSESS1.")) {
                return false;
            }
            if (portalSessionExpiresAtMs <= 0L) {
                return true;
            }
            // Tru hao 20 giay an toan truoc moc het han 01 gio tren may chu
            return System.currentTimeMillis() + 20_000L < portalSessionExpiresAtMs;
        }

        public long getRemainingPortalSeconds() {
            if (portalSessionExpiresAtMs <= 0L) {
                return 0L;
            }
            long remMs = portalSessionExpiresAtMs - System.currentTimeMillis();
            return remMs > 0L ? (remMs / 1000L) : 0L;
        }

        /**
         * Tra ve token uu tien cho cau noi STAFF_WINAPP_RPC_V70 (uu tien ANMSESS1.* con han 01 gio).
         */
        public String getEffectiveRpcToken() {
            if (hasValidPortalToken1H()) {
                return portalSessionToken;
            }
            return sessionToken;
        }

        public String getLocalizedRoleBadge(boolean isEn) {
            if (PORTAL_ROLE_ROOT_ADMIN.equals(portalRole)) {
                return isEn ? "ROOT ADMIN (Full Access)" : "ADMIN GỐC (Toàn quyền)";
            }
            if (PORTAL_ROLE_ADMIN.equals(portalRole)) {
                return isEn ? "MANAGER / SUB-ADMIN" : "QUẢN TRỊ & PHÊ DUYỆT";
            }
            if (PORTAL_ROLE_ACCOUNTANT.equals(portalRole)) {
                return isEn ? "ACCOUNTING & E-INVOICE" : "KẾ TOÁN & HÓA ĐƠN";
            }
            if (PORTAL_ROLE_TECHNICIAN.equals(portalRole)) {
                return isEn ? "FIELD TECHNICIAN" : "KỸ THUẬT VIÊN HIỆN TRƯỜNG";
            }
            if (PORTAL_ROLE_VIEWER.equals(portalRole)) {
                return isEn ? "INTERNAL VIEWER" : "TRA CỨU NỘI BỘ";
            }
            return isEn ? "SALES & CUSTOMER CARE" : "CSKH & KINH DOANH";
        }

        public StaffSession withActiveEntity(String nextEntity) {
            return new StaffSession(
                    staffId,
                    account,
                    fullName,
                    role,
                    StaffConfig.normalizeEntityCode(nextEntity),
                    allowedEntities,
                    sessionToken,
                    issuedAt,
                    offlineDemoMode,
                    portalRole,
                    portalSessionToken,
                    portalSessionExpiresAtMs,
                    department,
                    deviceRecordId
            );
        }

        public StaffSession withUpdatedPortalToken(String newPortalToken, long newExpiresAtMs) {
            return new StaffSession(
                    staffId,
                    account,
                    fullName,
                    role,
                    activeEntity,
                    allowedEntities,
                    sessionToken,
                    issuedAt,
                    offlineDemoMode,
                    portalRole,
                    newPortalToken,
                    newExpiresAtMs,
                    department,
                    deviceRecordId
            );
        }

        /**
         * Xuat JSON phuc vu cau noi WebView noi bo (AnNguyenStaffBridge.getSessionJson()).
         */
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
                obj.put("sessionToken", !portalSessionToken.isEmpty() ? portalSessionToken : sessionToken);
                obj.put("mobileSessionToken", sessionToken);
                obj.put("portalSessionExpiresAtMs", portalSessionExpiresAtMs);
                obj.put("deviceId", getOrCreateDeviceId(ctx));
                obj.put("deviceModel", getDeviceModelLabel());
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
            String legacyRole = j.optString("role", ROLE_STAFF_TECH_CS);
            String acc = j.optString("account", "");
            return new StaffSession(
                    j.optString("staffId", "STF-USER"),
                    acc,
                    j.optString("fullName", acc),
                    legacyRole,
                    j.optString("activeEntity", StaffConfig.ENTITY_AN_NGUYEN),
                    j.optString("allowedEntities", StaffConfig.ENTITY_BOTH),
                    j.optString("sessionToken", ""),
                    j.optString("issuedAt", ""),
                    j.optBoolean("offlineDemoMode", false),
                    j.optString("portalRole", inferDefaultPortalRole(legacyRole, acc)),
                    j.optString("portalSessionToken", ""),
                    j.optLong("portalSessionExpiresAtMs", 0L),
                    j.optString("department", ""),
                    j.optString("deviceRecordId", "")
            );
        }
    }

    public static String normalizePortalRole(String rawPortalRole, String fallbackMobileRole, String accountOpt) {
        String p = safeTrim(rawPortalRole, "").toUpperCase(Locale.US);
        if (PORTAL_ROLE_ROOT_ADMIN.equals(p)
                || PORTAL_ROLE_ADMIN.equals(p)
                || PORTAL_ROLE_ACCOUNTANT.equals(p)
                || PORTAL_ROLE_CSKH.equals(p)
                || PORTAL_ROLE_TECHNICIAN.equals(p)
                || PORTAL_ROLE_VIEWER.equals(p)) {
            return p;
        }
        if (ROLE_MANAGER_ADMIN.equals(p)) {
            return inferDefaultPortalRole(ROLE_MANAGER_ADMIN, accountOpt);
        }
        if (ROLE_ACCOUNTANT.equals(p)) {
            return PORTAL_ROLE_ACCOUNTANT;
        }
        if (ROLE_STAFF_TECH_CS.equals(p)) {
            return PORTAL_ROLE_CSKH;
        }
        return inferDefaultPortalRole(fallbackMobileRole, accountOpt);
    }

    public static String normalizeMobileRoleGroup(String rawMobileGroup, String portalRole) {
        String p = safeTrim(portalRole, "").toUpperCase(Locale.US);
        if (PORTAL_ROLE_ROOT_ADMIN.equals(p) || PORTAL_ROLE_ADMIN.equals(p)) {
            return ROLE_MANAGER_ADMIN;
        }
        if (PORTAL_ROLE_ACCOUNTANT.equals(p)) {
            return ROLE_ACCOUNTANT;
        }
        String m = safeTrim(rawMobileGroup, "").toUpperCase(Locale.US);
        if (ROLE_MANAGER_ADMIN.equals(m) || ROLE_ACCOUNTANT.equals(m) || ROLE_STAFF_TECH_CS.equals(m)) {
            return m;
        }
        return ROLE_STAFF_TECH_CS;
    }

    private static String inferDefaultPortalRole(String mobileRole, String accountOpt) {
        String m = safeTrim(mobileRole, "").toUpperCase(Locale.US);
        String acc = safeTrim(accountOpt, "").toLowerCase(Locale.US);
        if (ROLE_MANAGER_ADMIN.equals(m)) {
            if ("info@annguyenmed.vn".equals(acc) || "admin".equals(acc)) {
                return PORTAL_ROLE_ROOT_ADMIN;
            }
            return PORTAL_ROLE_ADMIN;
        }
        if (ROLE_ACCOUNTANT.equals(m)) {
            return PORTAL_ROLE_ACCOUNTANT;
        }
        return PORTAL_ROLE_CSKH;
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_VAULT, Context.MODE_PRIVATE);
    }

    private static SecretKey getOrCreateHardwareAesKey() throws GeneralSecurityException {
        try {
            KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
            ks.load(null);
            KeyStore.Entry existing = ks.getEntry(KEYSTORE_ALIAS, null);
            if (existing instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) existing).getSecretKey();
            }
        } catch (java.io.IOException ioEx) {
            throw new GeneralSecurityException("Khong mo duoc AndroidKeyStore: " + ioEx.getMessage(), ioEx);
        }

        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    public static synchronized boolean saveSession(Context ctx, StaffSession session) {
        if (ctx == null || session == null) {
            return false;
        }
        try {
            byte[] plain = session.toJson().toString().getBytes(StandardCharsets.UTF_8);
            SecretKey key = getOrCreateHardwareAesKey();
            Cipher cipher = Cipher.getInstance(AES_GCM_MODE);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(plain);

            prefs(ctx).edit()
                    .putString(PREF_ENC_SESSION_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                    .putString(PREF_ENC_SESSION_CT, Base64.encodeToString(ct, Base64.NO_WRAP))
                    .apply();
            sUnlockedInMemory = true;
            sLastBackgroundedAtMs = 0L;
            return true;
        } catch (GeneralSecurityException | JSONException ex) {
            return false;
        }
    }

    public static synchronized StaffSession loadSession(Context ctx) {
        if (ctx == null) {
            return null;
        }
        SharedPreferences sp = prefs(ctx);
        String ivB64 = sp.getString(PREF_ENC_SESSION_IV, "");
        String ctB64 = sp.getString(PREF_ENC_SESSION_CT, "");
        if (ivB64 == null || ivB64.isEmpty() || ctB64 == null || ctB64.isEmpty()) {
            return null;
        }
        try {
            byte[] iv = Base64.decode(ivB64, Base64.NO_WRAP);
            byte[] ct = Base64.decode(ctB64, Base64.NO_WRAP);
            SecretKey key = getOrCreateHardwareAesKey();
            Cipher cipher = Cipher.getInstance(AES_GCM_MODE);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] plain = cipher.doFinal(ct);
            JSONObject obj = new JSONObject(new String(plain, StandardCharsets.UTF_8));
            StaffSession loaded = StaffSession.fromJson(obj);
            if (loaded.sessionToken.isEmpty() && !loaded.offlineDemoMode) {
                return null;
            }
            return loaded;
        } catch (GeneralSecurityException | JSONException | IllegalArgumentException ex) {
            return null;
        }
    }

    public static boolean hasActiveSession(Context ctx) {
        return loadSession(ctx) != null;
    }

    public static synchronized StaffSession updateActiveEntity(Context ctx, String nextEntity) {
        StaffSession cur = loadSession(ctx);
        if (cur == null) {
            return null;
        }
        StaffSession updated = cur.withActiveEntity(nextEntity);
        saveSession(ctx, updated);
        return updated;
    }

    public static synchronized StaffSession updatePortalSessionToken(
            Context ctx,
            String newPortalToken,
            long newExpiresAtMs) {
        StaffSession cur = loadSession(ctx);
        if (cur == null) {
            return null;
        }
        StaffSession updated = cur.withUpdatedPortalToken(newPortalToken, newExpiresAtMs);
        saveSession(ctx, updated);
        return updated;
    }

    public static boolean hasPinConfigured(Context ctx) {
        if (ctx == null) {
            return false;
        }
        String h = prefs(ctx).getString(PREF_PIN_HASH, "");
        return h != null && !h.isEmpty();
    }

    public static boolean hasPinSet(Context ctx) {
        return hasPinConfigured(ctx);
    }

    public static synchronized boolean savePin(Context ctx, String pin6) {
        if (ctx == null || pin6 == null || !pin6.matches("\\d{6}")) {
            return false;
        }
        try {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            String saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP);
            String hashHex = derivePinHashHex(pin6, salt);
            prefs(ctx).edit()
                    .putString(PREF_PIN_SALT, saltB64)
                    .putString(PREF_PIN_HASH, hashHex)
                    .putInt(PREF_PIN_FAIL_COUNT, 0)
                    .putLong(PREF_PIN_LOCK_UNTIL_MS, 0L)
                    .apply();
            sUnlockedInMemory = true;
            return true;
        } catch (GeneralSecurityException ex) {
            return false;
        }
    }

    public static boolean setPin(Context ctx, String pin6) {
        return savePin(ctx, pin6);
    }

    public static long getPinLockoutRemainingSeconds(Context ctx) {
        if (ctx == null) {
            return 0L;
        }
        long until = prefs(ctx).getLong(PREF_PIN_LOCK_UNTIL_MS, 0L);
        long rem = until - System.currentTimeMillis();
        return rem > 0L ? ((rem + 999L) / 1000L) : 0L;
    }

    public static synchronized boolean verifyPin(Context ctx, String candidatePin) {
        if (ctx == null || candidatePin == null || !candidatePin.matches("\\d{6}")) {
            return false;
        }
        if (getPinLockoutRemainingSeconds(ctx) > 0L) {
            return false;
        }
        SharedPreferences sp = prefs(ctx);
        String saltB64 = sp.getString(PREF_PIN_SALT, "");
        String expectedHex = sp.getString(PREF_PIN_HASH, "");
        if (saltB64 == null || saltB64.isEmpty() || expectedHex == null || expectedHex.isEmpty()) {
            return false;
        }
        try {
            byte[] salt = Base64.decode(saltB64, Base64.NO_WRAP);
            String actualHex = derivePinHashHex(candidatePin, salt);
            boolean matched = MessageDigest.isEqual(
                    expectedHex.getBytes(StandardCharsets.UTF_8),
                    actualHex.getBytes(StandardCharsets.UTF_8)
            );
            if (matched) {
                sp.edit()
                        .putInt(PREF_PIN_FAIL_COUNT, 0)
                        .putLong(PREF_PIN_LOCK_UNTIL_MS, 0L)
                        .apply();
                markUnlockedNow(ctx);
                return true;
            }
            int fails = sp.getInt(PREF_PIN_FAIL_COUNT, 0) + 1;
            SharedPreferences.Editor ed = sp.edit().putInt(PREF_PIN_FAIL_COUNT, fails);
            if (fails >= MAX_PIN_ATTEMPTS_BEFORE_COOLDOWN) {
                ed.putLong(PREF_PIN_LOCK_UNTIL_MS, System.currentTimeMillis() + PIN_COOLDOWN_MS);
                ed.putInt(PREF_PIN_FAIL_COUNT, 0);
            }
            ed.apply();
            return false;
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            return false;
        }
    }

    private static String derivePinHashHex(String pin6, byte[] salt) throws GeneralSecurityException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] pinBytes = ("ANM_STAFF_PIN_V1|" + pin6).getBytes(StandardCharsets.UTF_8);
        md.update(salt);
        byte[] state = md.digest(pinBytes);
        for (int i = 1; i < PIN_HASH_ITERATIONS; i++) {
            md.reset();
            md.update(state);
            md.update(salt);
            state = md.digest(pinBytes);
        }
        StringBuilder sb = new StringBuilder(state.length * 2);
        for (byte b : state) {
            int v = b & 0xFF;
            if (v < 16) {
                sb.append('0');
            }
            sb.append(Integer.toHexString(v));
        }
        return sb.toString().toUpperCase(Locale.US);
    }

    public static boolean isBiometricEnabled(Context ctx) {
        if (ctx == null) {
            return true;
        }
        return prefs(ctx).getBoolean(PREF_BIOMETRIC_ENABLED, true);
    }

    public static void setBiometricEnabled(Context ctx, boolean enabled) {
        if (ctx == null) {
            return;
        }
        prefs(ctx).edit().putBoolean(PREF_BIOMETRIC_ENABLED, enabled).apply();
    }

    public static void markUnlockedNow(Context ctx) {
        sUnlockedInMemory = true;
        sLastBackgroundedAtMs = 0L;
    }

    public static void markAppBackgroundedNow(Context ctx) {
        sLastBackgroundedAtMs = System.currentTimeMillis();
    }

    public static boolean isUnlockRequired(Context ctx) {
        StaffSession sess = loadSession(ctx);
        if (sess == null) {
            return true;
        }
        if (!hasPinConfigured(ctx)) {
            return false;
        }
        if (!sUnlockedInMemory) {
            return true;
        }
        if (sLastBackgroundedAtMs > 0L
                && (System.currentTimeMillis() - sLastBackgroundedAtMs) > AUTO_RELOCK_IDLE_MS) {
            sUnlockedInMemory = false;
            return true;
        }
        return false;
    }

    public static synchronized void clearSessionOnly(Context ctx) {
        sUnlockedInMemory = false;
        sLastBackgroundedAtMs = 0L;
        if (ctx == null) {
            return;
        }
        prefs(ctx).edit()
                .remove(PREF_ENC_SESSION_IV)
                .remove(PREF_ENC_SESSION_CT)
                .apply();
    }

    public static synchronized void clearSessionAndPin(Context ctx) {
        sUnlockedInMemory = false;
        sLastBackgroundedAtMs = 0L;
        if (ctx == null) {
            return;
        }
        prefs(ctx).edit()
                .remove(PREF_ENC_SESSION_IV)
                .remove(PREF_ENC_SESSION_CT)
                .remove(PREF_PIN_SALT)
                .remove(PREF_PIN_HASH)
                .remove(PREF_PIN_FAIL_COUNT)
                .remove(PREF_PIN_LOCK_UNTIL_MS)
                .apply();
    }

    public static String getOrCreateDeviceId(Context ctx) {
        if (ctx != null) {
            try {
                String aid = Settings.Secure.getString(
                        ctx.getContentResolver(),
                        Settings.Secure.ANDROID_ID
                );
                if (aid != null && aid.trim().length() >= 8
                        && !"9774d56d682e549c".equalsIgnoreCase(aid.trim())) {
                    return "AND-" + aid.trim().toUpperCase(Locale.US);
                }
            } catch (RuntimeException ignored) {
            }
            SharedPreferences sp = prefs(ctx);
            String saved = sp.getString(PREF_FALLBACK_DEVICE_ID, "");
            if (saved != null && !saved.isEmpty()) {
                return saved;
            }
            String generated = "AND-" + UUID.randomUUID().toString().replace("-", "")
                    .substring(0, 14).toUpperCase(Locale.US);
            sp.edit().putString(PREF_FALLBACK_DEVICE_ID, generated).apply();
            return generated;
        }
        return "AND-STAFF-MOBILE";
    }

    public static String getDeviceModelLabel() {
        String man = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String mod = Build.MODEL == null ? "Android" : Build.MODEL.trim();
        if (mod.toLowerCase(Locale.US).startsWith(man.toLowerCase(Locale.US))) {
            return mod;
        }
        return (man + " " + mod).trim();
    }

    private static String safeTrim(String val, String defVal) {
        if (val == null) {
            return defVal;
        }
        String t = val.trim();
        return t.isEmpty() ? defVal : t;
    }
}
