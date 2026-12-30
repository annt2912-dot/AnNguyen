package com.annguyen.staff;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Co so du lieu tam thong minh tren may tram Android (Giai doan 3.1 - v2.0.0 Dong bo WebScript v9.6):
 * - Nen GZIP + Ma hoa phan cung AndroidKeyStore (AES-256-GCM) tach biet theo tung tai khoan nhan su.
 * - Moi lan Login / Mo khoa PIN 6 so / Van tay hien thi ban lam viec ngay tu bo nho may, sau do chi
 *   dong bo vi sai (Delta SHA-256) nhung phan khu co su thay doi tren may chu.
 * - Chinh sach Vong doi Tu dong 2 Tang:
 *   1) Mail cong ty (@annguyenmed.vn): Tai san toan bo chi muc + noi dung HTML + danh sach dinh kem
 *      trong 15 NGAY gan nhat (mac dinh 15 ngay, tuy chinh 7..30 ngay) de mo doc nhanh nhat.
 *   2) Tat ca tai nguyen & phan khu nghiep vu khac (EXEC_DUAL, CSTECH, ACCOUNTING, WMS, XML_BCTC_EGP,
 *      AMIS, MAIL_BGD_APPROVALS, Danh ba MST): Luu tam trong vong doi 1 THANG (30 NGAY).
 */
public final class StaffLocalVaultDbV96 extends SQLiteOpenHelper {

    public static final String SCOPE_EXEC_DUAL = "EXEC_DUAL";
    public static final String SCOPE_WMS_CATALOG_STOCK = "WMS_CATALOG_STOCK";
    public static final String SCOPE_MAIL_BGD_APPROVALS = "MAIL_BGD_APPROVALS";

    private static final String DB_NAME = "annguyen_staff_v96_workstation_vault.db";
    private static final int DB_VERSION = 1;

    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String VAULT_KEY_ALIAS = "annguyen_staff_sqlite_vault_aes256_v96";
    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final byte PAYLOAD_FLAG_RAW_UTF8 = 0x01;
    private static final byte PAYLOAD_FLAG_GZIP_UTF8 = 0x02;

    private static volatile StaffLocalVaultDbV96 sInstance;

    public static final class SnapshotRecord {
        public final String scopeKey;
        public final String dataHash;
        public final JSONObject payloadJson;
        public final String updatedHm;
        public final long updatedEpochMs;
        public final long verifiedEpochMs;
        public final long expiresEpochMs;

        public SnapshotRecord(String scopeKey, String dataHash, JSONObject payloadJson,
                              String updatedHm, long updatedEpochMs, long verifiedEpochMs, long expiresEpochMs) {
            this.scopeKey = scopeKey == null ? "" : scopeKey;
            this.dataHash = dataHash == null ? "" : dataHash;
            this.payloadJson = payloadJson;
            this.updatedHm = updatedHm == null ? "" : updatedHm;
            this.updatedEpochMs = updatedEpochMs;
            this.verifiedEpochMs = verifiedEpochMs;
            this.expiresEpochMs = expiresEpochMs;
        }

        public boolean isExpiredNow() {
            return System.currentTimeMillis() > expiresEpochMs;
        }
    }

    public static final class AssignedMailboxItem {
        public final String mailboxEmail;
        public final String displayName;
        public final String mailboxType;
        public final boolean canRead;
        public final boolean canSend;
        public final boolean canDelete;
        public final boolean canSubmitBgd;
        public final boolean isDefaultSend;

        public AssignedMailboxItem(String mailboxEmail, String displayName, String mailboxType,
                                   boolean canRead, boolean canSend, boolean canDelete,
                                   boolean canSubmitBgd, boolean isDefaultSend) {
            this.mailboxEmail = safeLower(mailboxEmail);
            this.displayName = safeTrim(displayName).isEmpty() ? this.mailboxEmail : safeTrim(displayName);
            this.mailboxType = safeTrim(mailboxType).isEmpty() ? "SHARED" : safeTrim(mailboxType).toUpperCase(Locale.US);
            this.canRead = canRead;
            this.canSend = canSend;
            this.canDelete = canDelete;
            this.canSubmitBgd = canSubmitBgd;
            this.isDefaultSend = isDefaultSend;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("mailboxEmail", mailboxEmail);
            o.put("displayName", displayName);
            o.put("mailboxType", mailboxType);
            o.put("canRead", canRead);
            o.put("canSend", canSend);
            o.put("canDelete", canDelete);
            o.put("canSubmitBgd", canSubmitBgd);
            o.put("isDefaultSend", isDefaultSend);
            return o;
        }

        public static AssignedMailboxItem fromJson(JSONObject src) {
            if (src == null) return null;
            String email = src.optString("mailboxEmail", src.optString("email", "")).trim();
            if (email.isEmpty()) return null;
            return new AssignedMailboxItem(
                    email,
                    src.optString("displayName", src.optString("label", email)),
                    src.optString("mailboxType", src.optString("type", "SHARED")),
                    src.optBoolean("canRead", true),
                    src.optBoolean("canSend", false),
                    src.optBoolean("canDelete", false),
                    src.optBoolean("canSubmitBgd", true),
                    src.optBoolean("isDefaultSend", false)
            );
        }
    }

    public static final class CachedMailMessage {
        public final String compositeKey;
        public final String mailboxEmail;
        public final String folder;
        public final String messageId;
        public final String subject;
        public final String fromAddress;
        public final String toAddress;
        public final String ccAddress;
        public final String snippet;
        public final String dateDisplay;
        public final long dateEpochMs;
        public final boolean isRead;
        public final boolean isStarred;
        public final boolean hasAttachments;
        public final String repliedBy;
        public final String bgdStatus;
        public final boolean hasCachedBody;
        public final String bodyHtml;
        public final String bodyText;
        public final JSONArray attachmentsArray;

        public CachedMailMessage(String compositeKey, String mailboxEmail, String folder, String messageId,
                                 String subject, String fromAddress, String toAddress, String ccAddress,
                                 String snippet, String dateDisplay, long dateEpochMs,
                                 boolean isRead, boolean isStarred, boolean hasAttachments,
                                 String repliedBy, String bgdStatus, boolean hasCachedBody,
                                 String bodyHtml, String bodyText, JSONArray attachmentsArray) {
            this.compositeKey = safeTrim(compositeKey);
            this.mailboxEmail = safeLower(mailboxEmail);
            this.folder = safeTrim(folder).isEmpty() ? "INBOX" : safeTrim(folder).toUpperCase(Locale.US);
            this.messageId = safeTrim(messageId);
            this.subject = safeTrim(subject).isEmpty() ? "(Không tiêu đề)" : safeTrim(subject);
            this.fromAddress = safeTrim(fromAddress);
            this.toAddress = safeTrim(toAddress);
            this.ccAddress = safeTrim(ccAddress);
            this.snippet = safeTrim(snippet);
            this.dateDisplay = safeTrim(dateDisplay);
            this.dateEpochMs = dateEpochMs;
            this.isRead = isRead;
            this.isStarred = isStarred;
            this.hasAttachments = hasAttachments;
            this.repliedBy = safeTrim(repliedBy);
            this.bgdStatus = safeTrim(bgdStatus);
            this.hasCachedBody = hasCachedBody;
            this.bodyHtml = bodyHtml == null ? "" : bodyHtml;
            this.bodyText = bodyText == null ? "" : bodyText;
            this.attachmentsArray = attachmentsArray != null ? attachmentsArray : new JSONArray();
        }
    }

    public static final class OutboxActionRecord {
        public final long rowId;
        public final String idempotencyKey;
        public final String accountKey;
        public final String entityCode;
        public final String actionName;
        public final JSONObject payloadJson;
        public final String blobCacheKey;
        public final long createdEpochMs;
        public final int retryCount;

        public OutboxActionRecord(long rowId, String idempotencyKey, String accountKey, String entityCode,
                                  String actionName, JSONObject payloadJson, String blobCacheKey,
                                  long createdEpochMs, int retryCount) {
            this.rowId = rowId;
            this.idempotencyKey = safeTrim(idempotencyKey);
            this.accountKey = safeTrim(accountKey);
            this.entityCode = LegalInfo.normalizeEntityCode(entityCode);
            this.actionName = safeTrim(actionName);
            this.payloadJson = payloadJson != null ? payloadJson : new JSONObject();
            this.blobCacheKey = safeTrim(blobCacheKey);
            this.createdEpochMs = createdEpochMs;
            this.retryCount = retryCount;
        }
    }

    public static final class VaultCleanupSummary {
        public final int purgedMailCount;
        public final int purgedSnapshotCount;
        public final int purgedTaxCount;
        public final int purgedBlobCount;

        public VaultCleanupSummary(int purgedMailCount, int purgedSnapshotCount, int purgedTaxCount, int purgedBlobCount) {
            this.purgedMailCount = purgedMailCount;
            this.purgedSnapshotCount = purgedSnapshotCount;
            this.purgedTaxCount = purgedTaxCount;
            this.purgedBlobCount = purgedBlobCount;
        }
    }

    private StaffLocalVaultDbV96(Context ctx) {
        super(ctx.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    public static synchronized StaffLocalVaultDbV96 getInstance(Context ctx) {
        if (sInstance == null) sInstance = new StaffLocalVaultDbV96(ctx);
        return sInstance;
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        try { db.enableWriteAheadLogging(); } catch (RuntimeException ignored) {}
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS erp_snapshots_30d ("
                + "account_key TEXT NOT NULL, scope_key TEXT NOT NULL, data_hash TEXT NOT NULL, "
                + "enc_payload TEXT NOT NULL, updated_hm TEXT NOT NULL, updated_epoch_ms INTEGER NOT NULL, "
                + "verified_epoch_ms INTEGER NOT NULL, expires_epoch_ms INTEGER NOT NULL, "
                + "PRIMARY KEY (account_key, scope_key))");

        db.execSQL("CREATE TABLE IF NOT EXISTS company_mailboxes_15d ("
                + "account_key TEXT PRIMARY KEY, enc_mailboxes_json TEXT NOT NULL, "
                + "enc_signatures_json TEXT NOT NULL, updated_epoch_ms INTEGER NOT NULL, expires_epoch_ms INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS company_mail_15d ("
                + "account_key TEXT NOT NULL, composite_key TEXT NOT NULL, mailbox_email TEXT NOT NULL, "
                + "folder TEXT NOT NULL, message_id TEXT NOT NULL, date_epoch_ms INTEGER NOT NULL, "
                + "is_read INTEGER NOT NULL DEFAULT 1, is_starred INTEGER NOT NULL DEFAULT 0, "
                + "has_attachments INTEGER NOT NULL DEFAULT 0, has_body INTEGER NOT NULL DEFAULT 0, "
                + "enc_header_json TEXT NOT NULL, enc_body_json TEXT NOT NULL DEFAULT '', "
                + "cached_epoch_ms INTEGER NOT NULL, expires_epoch_ms INTEGER NOT NULL, "
                + "PRIMARY KEY (account_key, composite_key))");

        db.execSQL("CREATE INDEX IF NOT EXISTS idx_mail15_box_date "
                + "ON company_mail_15d (account_key, mailbox_email, folder, date_epoch_ms DESC)");

        db.execSQL("CREATE TABLE IF NOT EXISTS tax_directory_30d ("
                + "tax_code TEXT PRIMARY KEY, code_kind TEXT NOT NULL, enc_profile_json TEXT NOT NULL, "
                + "updated_epoch_ms INTEGER NOT NULL, expires_epoch_ms INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS offline_outbox_queue ("
                + "row_id INTEGER PRIMARY KEY AUTOINCREMENT, idempotency_key TEXT NOT NULL UNIQUE, "
                + "account_key TEXT NOT NULL, entity_code TEXT NOT NULL, action_name TEXT NOT NULL, "
                + "enc_payload_json TEXT NOT NULL, blob_cache_key TEXT NOT NULL DEFAULT '', "
                + "created_epoch_ms INTEGER NOT NULL, retry_count INTEGER NOT NULL DEFAULT 0, "
                + "last_error TEXT NOT NULL DEFAULT '')");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        onCreate(db);
    }

    private static String safeTrim(String s) { return s == null ? "" : s.trim(); }
    private static String safeLower(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.US); }

    public static String buildAccountKey(String rawAccount) {
        String norm = SecureSessionStore.normalizeAccountId(rawAccount);
        if (norm.isEmpty()) return "ANON_WORKSTATION";
        String hex = StaffConfig.sha256HexUpper(("ANM-V96-SQLITE-VAULT|" + norm).getBytes(StandardCharsets.UTF_8));
        return hex.length() >= 32 ? hex.substring(0, 32) : hex;
    }

    public static String scopeCsTech(String entityCode) { return "CSTECH_" + LegalInfo.normalizeEntityCode(entityCode); }
    public static String scopeAccounting(String entityCode) { return "ACCOUNTING_" + LegalInfo.normalizeEntityCode(entityCode); }
    public static String scopeXmlBctcEgp(String entityCode) { return "XML_BCTC_EGP_" + LegalInfo.normalizeEntityCode(entityCode); }
    public static String scopeAmisBrief(String entityCode) { return "AMIS_BRIEF_" + LegalInfo.normalizeEntityCode(entityCode); }

    // =========================================================================
    // Nen GZIP + Ma hoa Phan cung AndroidKeyStore (AES-256-GCM)
    // =========================================================================

    private static SecretKey getOrCreateHardwareVaultKey() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
        ks.load(null);
        Key existing = ks.getKey(VAULT_KEY_ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;

        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                VAULT_KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    private static void resetHardwareVaultKeyQuietly() {
        try {
            KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(VAULT_KEY_ALIAS)) ks.deleteEntry(VAULT_KEY_ALIAS);
        } catch (GeneralSecurityException | IOException ignored) {}
    }

    static byte[] encryptRawBytesHardware(byte[] plainBytes) throws GeneralSecurityException, IOException {
        try {
            return doEncryptRawBytes(plainBytes);
        } catch (GeneralSecurityException firstErr) {
            resetHardwareVaultKeyQuietly();
            return doEncryptRawBytes(plainBytes);
        }
    }

    private static byte[] doEncryptRawBytes(byte[] plainBytes) throws GeneralSecurityException, IOException {
        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateHardwareVaultKey());
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(plainBytes);
        byte[] out = new byte[1 + iv.length + ct.length];
        out[0] = (byte) iv.length;
        System.arraycopy(iv, 0, out, 1, iv.length);
        System.arraycopy(ct, 0, out, 1 + iv.length, ct.length);
        return out;
    }

    static byte[] decryptRawBytesHardware(byte[] combined) throws GeneralSecurityException, IOException {
        if (combined == null || combined.length < 16) {
            throw new GeneralSecurityException("Invalid encrypted local vault record.");
        }
        int ivLen = combined[0] & 0xFF;
        if (ivLen < 12 || ivLen > 16 || combined.length <= 1 + ivLen) {
            throw new GeneralSecurityException("Malformed AES-GCM IV header.");
        }
        byte[] iv = new byte[ivLen];
        byte[] ct = new byte[combined.length - 1 - ivLen];
        System.arraycopy(combined, 1, iv, 0, ivLen);
        System.arraycopy(combined, 1 + ivLen, ct, 0, ct.length);
        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateHardwareVaultKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
        return cipher.doFinal(ct);
    }

    private static String encryptCompressedUtf8(String plainText) throws GeneralSecurityException, IOException {
        byte[] utf8 = (plainText == null ? "" : plainText).getBytes(StandardCharsets.UTF_8);
        byte[] framed;
        if (utf8.length >= 512) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bos.write(PAYLOAD_FLAG_GZIP_UTF8);
            try (GZIPOutputStream gos = new GZIPOutputStream(bos)) { gos.write(utf8); }
            framed = bos.toByteArray();
        } else {
            framed = new byte[1 + utf8.length];
            framed[0] = PAYLOAD_FLAG_RAW_UTF8;
            System.arraycopy(utf8, 0, framed, 1, utf8.length);
        }
        return Base64.encodeToString(encryptRawBytesHardware(framed), Base64.NO_WRAP);
    }

    private static String decryptCompressedUtf8(String b64Cipher) throws GeneralSecurityException, IOException {
        if (b64Cipher == null || b64Cipher.isEmpty()) return "";
        byte[] framed = decryptRawBytesHardware(Base64.decode(b64Cipher, Base64.NO_WRAP));
        if (framed.length == 0) return "";
        if (framed[0] == PAYLOAD_FLAG_GZIP_UTF8) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(framed, 1, framed.length - 1))) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = gis.read(buf)) != -1) out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
        return new String(framed, 1, framed.length - 1, StandardCharsets.UTF_8);
    }

    // =========================================================================
    // 1. Quan ly Snapshot Nghiep vu v9.6 (Vong doi Tam 1 Thang = 30 Ngay)
    // =========================================================================

    public synchronized void saveSnapshot30d(String rawAccount, String scopeKey, String dataHash,
                                             JSONObject payloadJson, String updatedHm) {
        if (payloadJson == null || scopeKey == null || scopeKey.trim().isEmpty()) return;
        try {
            long now = System.currentTimeMillis();
            String jsonStr = payloadJson.toString();
            String cleanHash = (dataHash == null || dataHash.trim().isEmpty())
                    ? StaffConfig.sha256HexUpper(jsonStr.getBytes(StandardCharsets.UTF_8)).substring(0, 32)
                    : dataHash.trim().toUpperCase(Locale.US);

            ContentValues cv = new ContentValues();
            cv.put("account_key", buildAccountKey(rawAccount));
            cv.put("scope_key", scopeKey.trim().toUpperCase(Locale.US));
            cv.put("data_hash", cleanHash);
            cv.put("enc_payload", encryptCompressedUtf8(jsonStr));
            cv.put("updated_hm", safeTrim(updatedHm));
            cv.put("updated_epoch_ms", now);
            cv.put("verified_epoch_ms", now);
            cv.put("expires_epoch_ms", now + StaffConfig.RESOURCE_CACHE_TTL_MS);

            getWritableDatabase().insertWithOnConflict("erp_snapshots_30d", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (GeneralSecurityException | IOException ignored) {}
    }

    public synchronized void touchSnapshotVerifiedAndRenew30d(String rawAccount, String scopeKey) {
        if (scopeKey == null || scopeKey.trim().isEmpty()) return;
        long now = System.currentTimeMillis();
        ContentValues cv = new ContentValues();
        cv.put("verified_epoch_ms", now);
        cv.put("expires_epoch_ms", now + StaffConfig.RESOURCE_CACHE_TTL_MS);
        getWritableDatabase().update("erp_snapshots_30d", cv,
                "account_key = ? AND scope_key = ?",
                new String[]{buildAccountKey(rawAccount), scopeKey.trim().toUpperCase(Locale.US)});
    }

    public synchronized SnapshotRecord loadSnapshot30d(String rawAccount, String scopeKey) {
        if (scopeKey == null || scopeKey.trim().isEmpty()) return null;
        String accKey = buildAccountKey(rawAccount);
        String cleanScope = scopeKey.trim().toUpperCase(Locale.US);
        long now = System.currentTimeMillis();

        try (Cursor c = getReadableDatabase().query("erp_snapshots_30d",
                new String[]{"data_hash", "enc_payload", "updated_hm", "updated_epoch_ms", "verified_epoch_ms", "expires_epoch_ms"},
                "account_key = ? AND scope_key = ?", new String[]{accKey, cleanScope}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                long expMs = c.getLong(5);
                if (now > expMs) {
                    getWritableDatabase().delete("erp_snapshots_30d",
                            "account_key = ? AND scope_key = ?", new String[]{accKey, cleanScope});
                    return null;
                }
                return new SnapshotRecord(cleanScope, c.getString(0),
                        new JSONObject(decryptCompressedUtf8(c.getString(1))),
                        c.getString(2), c.getLong(3), c.getLong(4), expMs);
            }
        } catch (GeneralSecurityException | IOException | JSONException corrupted) {
            getWritableDatabase().delete("erp_snapshots_30d",
                    "account_key = ? AND scope_key = ?", new String[]{accKey, cleanScope});
        }
        return null;
    }

    public synchronized Map<String, String> getKnownSnapshotHashesMap(String rawAccount) {
        Map<String, String> out = new HashMap<String, String>();
        long now = System.currentTimeMillis();
        try (Cursor c = getReadableDatabase().query("erp_snapshots_30d",
                new String[]{"scope_key", "data_hash"},
                "account_key = ? AND expires_epoch_ms > ?",
                new String[]{buildAccountKey(rawAccount), String.valueOf(now)}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String sk = c.getString(0), dh = c.getString(1);
                if (sk != null && dh != null && !dh.isEmpty()) out.put(sk, dh);
            }
        }
        return out;
    }

    public synchronized JSONObject buildKnownHashesJson(String rawAccount) {
        JSONObject obj = new JSONObject();
        for (Map.Entry<String, String> entry : getKnownSnapshotHashesMap(rawAccount).entrySet()) {
            try { obj.put(entry.getKey(), entry.getValue()); } catch (JSONException ignored) {}
        }
        return obj;
    }

    public synchronized int getActiveSnapshotCount(String rawAccount) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM erp_snapshots_30d WHERE account_key = ? AND expires_epoch_ms > ?",
                new String[]{buildAccountKey(rawAccount), String.valueOf(System.currentTimeMillis())})) {
            if (c != null && c.moveToFirst()) return c.getInt(0);
        }
        return 0;
    }

    // =========================================================================
    // 2. Kho Mail Cong Ty (@annguyenmed.vn) — Tai San Toan Bo 15 Ngay Gan Nhat
    // =========================================================================

    private static long computeMailCutoffEpochMs(Context ctx) {
        return System.currentTimeMillis() - (StaffConfig.getConfiguredMailPrefetchDays(ctx) * 24L * 60L * 60L * 1000L);
    }

    private static long computeMailExpiryEpochMs(Context ctx, long msgDateEpochMs) {
        long windowMs = StaffConfig.getConfiguredMailPrefetchDays(ctx) * 24L * 60L * 60L * 1000L;
        long base = msgDateEpochMs > 1000000000000L ? msgDateEpochMs : System.currentTimeMillis();
        return base + windowMs;
    }

    public synchronized void saveAssignedMailboxesAndSignatures(Context ctx, String rawAccount,
                                                                JSONArray assignedMailboxesArr, JSONObject signaturesHtmlObj) {
        try {
            long now = System.currentTimeMillis();
            ContentValues cv = new ContentValues();
            cv.put("account_key", buildAccountKey(rawAccount));
            cv.put("enc_mailboxes_json", encryptCompressedUtf8(assignedMailboxesArr != null ? assignedMailboxesArr.toString() : "[]"));
            cv.put("enc_signatures_json", encryptCompressedUtf8(signaturesHtmlObj != null ? signaturesHtmlObj.toString() : "{}"));
            cv.put("updated_epoch_ms", now);
            cv.put("expires_epoch_ms", now + StaffConfig.RESOURCE_CACHE_TTL_MS);
            getWritableDatabase().insertWithOnConflict("company_mailboxes_15d", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (GeneralSecurityException | IOException ignored) {}
    }

    public synchronized List<AssignedMailboxItem> loadAssignedMailboxes(String rawAccount) {
        List<AssignedMailboxItem> list = new ArrayList<AssignedMailboxItem>();
        long now = System.currentTimeMillis();
        try (Cursor c = getReadableDatabase().query("company_mailboxes_15d",
                new String[]{"enc_mailboxes_json", "expires_epoch_ms"},
                "account_key = ?", new String[]{buildAccountKey(rawAccount)}, null, null, null)) {
            if (c != null && c.moveToFirst() && now <= c.getLong(1)) {
                JSONArray arr = new JSONArray(decryptCompressedUtf8(c.getString(0)));
                for (int i = 0; i < arr.length(); i++) {
                    AssignedMailboxItem item = AssignedMailboxItem.fromJson(arr.optJSONObject(i));
                    if (item != null && item.canRead) list.add(item);
                }
            }
        } catch (GeneralSecurityException | IOException | JSONException ignored) {}
        return list;
    }

    public synchronized String loadPersonalMailSignatureHtml(String rawAccount, String entityCode) {
        String normEnt = LegalInfo.normalizeEntityCode(entityCode);
        try (Cursor c = getReadableDatabase().query("company_mailboxes_15d",
                new String[]{"enc_signatures_json"},
                "account_key = ?", new String[]{buildAccountKey(rawAccount)}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                return new JSONObject(decryptCompressedUtf8(c.getString(0))).optString(normEnt, "");
            }
        } catch (GeneralSecurityException | IOException | JSONException ignored) {}
        return "";
    }

    public synchronized int upsertPrefetchedMailBatch15d(Context ctx, String rawAccount,
                                                         JSONArray messages15dArray, JSONObject prefetchedBodiesMap) {
        if (messages15dArray == null) return 0;
        String accKey = buildAccountKey(rawAccount);
        long now = System.currentTimeMillis();
        long cutoffMs = computeMailCutoffEpochMs(ctx);

        Map<String, String> existingBodies = new HashMap<String, String>();
        try (Cursor c = getReadableDatabase().query("company_mail_15d",
                new String[]{"composite_key", "enc_body_json"},
                "account_key = ? AND has_body = 1", new String[]{accKey}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String ck = c.getString(0), eb = c.getString(1);
                if (ck != null && eb != null && !eb.isEmpty()) existingBodies.put(ck, eb);
            }
        }

        SQLiteDatabase db = getWritableDatabase();
        int upserted = 0;
        db.beginTransaction();
        try {
            db.delete("company_mail_15d",
                    "account_key = ? AND (date_epoch_ms < ? OR expires_epoch_ms < ?)",
                    new String[]{accKey, String.valueOf(cutoffMs), String.valueOf(now)});

            for (int i = 0; i < messages15dArray.length(); i++) {
                JSONObject hdr = messages15dArray.optJSONObject(i);
                if (hdr == null) continue;
                String boxEmail = safeLower(hdr.optString("mailboxEmail", ""));
                String msgId = safeTrim(hdr.optString("messageId", ""));
                if (boxEmail.isEmpty() || msgId.isEmpty()) continue;

                String compKey = safeTrim(hdr.optString("compositeKey", boxEmail + "|" + msgId));
                long msgDateMs = hdr.optLong("dateEpochMs", now);
                if (msgDateMs > 0L && msgDateMs < cutoffMs) continue;

                JSONObject newBodyObj = prefetchedBodiesMap != null ? prefetchedBodiesMap.optJSONObject(compKey) : null;
                String encBody = "";
                int hasBodyFlag = 0;
                if (newBodyObj != null) {
                    encBody = encryptCompressedUtf8(newBodyObj.toString());
                    hasBodyFlag = 1;
                } else if (existingBodies.containsKey(compKey)) {
                    encBody = existingBodies.get(compKey);
                    hasBodyFlag = 1;
                }

                ContentValues cv = new ContentValues();
                cv.put("account_key", accKey);
                cv.put("composite_key", compKey);
                cv.put("mailbox_email", boxEmail);
                cv.put("folder", safeTrim(hdr.optString("folder", "INBOX")).toUpperCase(Locale.US));
                cv.put("message_id", msgId);
                cv.put("date_epoch_ms", msgDateMs > 0L ? msgDateMs : now);
                cv.put("is_read", hdr.optBoolean("isRead", true) ? 1 : 0);
                cv.put("is_starred", hdr.optBoolean("isStarred", false) ? 1 : 0);
                cv.put("has_attachments", hdr.optBoolean("hasAttachments", false) ? 1 : 0);
                cv.put("has_body", hasBodyFlag);
                cv.put("enc_header_json", encryptCompressedUtf8(hdr.toString()));
                cv.put("enc_body_json", encBody);
                cv.put("cached_epoch_ms", now);
                cv.put("expires_epoch_ms", computeMailExpiryEpochMs(ctx, msgDateMs));

                db.insertWithOnConflict("company_mail_15d", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
                upserted++;
            }

            if (prefetchedBodiesMap != null) {
                Iterator<String> keys = prefetchedBodiesMap.keys();
                while (keys.hasNext()) {
                    String ck = keys.next();
                    JSONObject bObj = prefetchedBodiesMap.optJSONObject(ck);
                    if (bObj == null) continue;
                    ContentValues bCv = new ContentValues();
                    bCv.put("has_body", 1);
                    bCv.put("enc_body_json", encryptCompressedUtf8(bObj.toString()));
                    db.update("company_mail_15d", bCv, "account_key = ? AND composite_key = ?", new String[]{accKey, ck});
                }
            }
            db.setTransactionSuccessful();
        } catch (GeneralSecurityException | IOException ignored) {
        } finally {
            db.endTransaction();
        }
        return upserted;
    }

    public synchronized void saveSingleMailBodyDetail(String rawAccount, String mailboxEmail, String messageId,
                                                      String bodyHtml, String bodyText, JSONArray attachmentsArray) {
        String box = safeLower(mailboxEmail), mid = safeTrim(messageId);
        if (box.isEmpty() || mid.isEmpty()) return;
        try {
            JSONObject bodyObj = new JSONObject();
            bodyObj.put("bodyHtml", bodyHtml == null ? "" : bodyHtml);
            bodyObj.put("bodyText", bodyText == null ? "" : bodyText);
            bodyObj.put("attachments", attachmentsArray != null ? attachmentsArray : new JSONArray());

            ContentValues cv = new ContentValues();
            cv.put("has_body", 1);
            cv.put("is_read", 1);
            cv.put("enc_body_json", encryptCompressedUtf8(bodyObj.toString()));
            getWritableDatabase().update("company_mail_15d", cv,
                    "account_key = ? AND composite_key = ?",
                    new String[]{buildAccountKey(rawAccount), box + "|" + mid});
        } catch (JSONException | GeneralSecurityException | IOException ignored) {}
    }

    public synchronized void updateLocalMailFlags(String rawAccount, String mailboxEmail, String messageId,
                                                  Boolean isReadOpt, Boolean isStarredOpt, boolean deleteFromLocalCache) {
        String accKey = buildAccountKey(rawAccount);
        String compKey = safeLower(mailboxEmail) + "|" + safeTrim(messageId);
        if (deleteFromLocalCache) {
            getWritableDatabase().delete("company_mail_15d",
                    "account_key = ? AND composite_key = ?", new String[]{accKey, compKey});
            return;
        }
        ContentValues cv = new ContentValues();
        if (isReadOpt != null) cv.put("is_read", isReadOpt ? 1 : 0);
        if (isStarredOpt != null) cv.put("is_starred", isStarredOpt ? 1 : 0);
        if (cv.size() > 0) {
            getWritableDatabase().update("company_mail_15d", cv,
                    "account_key = ? AND composite_key = ?", new String[]{accKey, compKey});
        }
    }

    public synchronized JSONArray getCachedMailBodyCompositeKeysJson(Context ctx, String rawAccount, String mailboxFilter) {
        JSONArray arr = new JSONArray();
        String accKey = buildAccountKey(rawAccount);
        long cutoffMs = computeMailCutoffEpochMs(ctx);
        String box = safeLower(mailboxFilter);

        String where = box.isEmpty()
                ? "account_key = ? AND has_body = 1 AND date_epoch_ms >= ?"
                : "account_key = ? AND has_body = 1 AND date_epoch_ms >= ? AND mailbox_email = ?";
        String[] args = box.isEmpty()
                ? new String[]{accKey, String.valueOf(cutoffMs)}
                : new String[]{accKey, String.valueOf(cutoffMs), box};

        try (Cursor c = getReadableDatabase().query("company_mail_15d",
                new String[]{"composite_key"}, where, args, null, null, "date_epoch_ms DESC", "600")) {
            while (c != null && c.moveToNext()) {
                String ck = c.getString(0);
                if (ck != null && !ck.isEmpty()) arr.put(ck);
            }
        }
        return arr;
    }

    public synchronized List<CachedMailMessage> queryCachedMailList15d(
            Context ctx, String rawAccount, String mailboxEmail,
            String folderOrFilter, String searchQuery, boolean includeFullBody) {
        List<CachedMailMessage> results = new ArrayList<CachedMailMessage>();
        String accKey = buildAccountKey(rawAccount);
        long cutoffMs = computeMailCutoffEpochMs(ctx);
        String box = safeLower(mailboxEmail);
        String fld = safeTrim(folderOrFilter).toUpperCase(Locale.US);
        String qLow = safeTrim(searchQuery).toLowerCase(Locale.getDefault());

        StringBuilder where = new StringBuilder("account_key = ? AND date_epoch_ms >= ?");
        List<String> argList = new ArrayList<String>();
        argList.add(accKey);
        argList.add(String.valueOf(cutoffMs));

        if (!box.isEmpty() && !"ALL".equalsIgnoreCase(box)) {
            where.append(" AND mailbox_email = ?");
            argList.add(box);
        }
        if ("STARRED".equals(fld)) where.append(" AND is_starred = 1");
        else if ("UNREAD".equals(fld)) where.append(" AND is_read = 0");
        else if ("INBOX".equals(fld) || "SENT".equals(fld)) {
            where.append(" AND folder = ?");
            argList.add(fld);
        }

        String[] cols = includeFullBody
                ? new String[]{"composite_key", "mailbox_email", "folder", "message_id", "date_epoch_ms",
                        "is_read", "is_starred", "has_attachments", "has_body", "enc_header_json", "enc_body_json"}
                : new String[]{"composite_key", "mailbox_email", "folder", "message_id", "date_epoch_ms",
                        "is_read", "is_starred", "has_attachments", "has_body", "enc_header_json"};

        try (Cursor c = getReadableDatabase().query("company_mail_15d", cols, where.toString(),
                argList.toArray(new String[0]), null, null, "date_epoch_ms DESC", "300")) {
            while (c != null && c.moveToNext()) {
                try {
                    JSONObject hdr = new JSONObject(decryptCompressedUtf8(c.getString(9)));
                    String subj = hdr.optString("subject", "(Không tiêu đề)");
                    String from = hdr.optString("from", "");
                    String to = hdr.optString("to", "");
                    String cc = hdr.optString("cc", "");
                    String snip = hdr.optString("snippet", "");

                    if (!qLow.isEmpty()) {
                        String hay = (subj + " " + from + " " + to + " " + snip).toLowerCase(Locale.getDefault());
                        if (!hay.contains(qLow)) continue;
                    }

                    boolean hasBody = c.getInt(8) == 1;
                    String bodyHtml = "", bodyText = "";
                    JSONArray attArr = null;
                    if (includeFullBody && hasBody && cols.length > 10) {
                        String encBody = c.getString(10);
                        if (encBody != null && !encBody.isEmpty()) {
                            JSONObject bObj = new JSONObject(decryptCompressedUtf8(encBody));
                            bodyHtml = bObj.optString("bodyHtml", "");
                            bodyText = bObj.optString("bodyText", "");
                            attArr = bObj.optJSONArray("attachments");
                        }
                    }

                    results.add(new CachedMailMessage(
                            c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                            subj, from, to, cc, snip, hdr.optString("dateDisplay", ""),
                            c.getLong(4), c.getInt(5) == 1, c.getInt(6) == 1, c.getInt(7) == 1,
                            hdr.optString("repliedBy", ""), hdr.optString("bgdStatus", ""),
                            hasBody, bodyHtml, bodyText, attArr
                    ));
                } catch (GeneralSecurityException | IOException | JSONException ignoredRow) {}
            }
        }
        return results;
    }

    public synchronized CachedMailMessage loadSingleCachedMail15d(Context ctx, String rawAccount,
                                                                  String mailboxEmail, String messageId) {
        String accKey = buildAccountKey(rawAccount);
        String compKey = safeLower(mailboxEmail) + "|" + safeTrim(messageId);
        try (Cursor c = getReadableDatabase().query("company_mail_15d",
                new String[]{"composite_key", "mailbox_email", "folder", "message_id", "date_epoch_ms",
                        "is_read", "is_starred", "has_attachments", "has_body", "enc_header_json", "enc_body_json"},
                "account_key = ? AND composite_key = ?", new String[]{accKey, compKey}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                JSONObject hdr = new JSONObject(decryptCompressedUtf8(c.getString(9)));
                boolean hasBody = c.getInt(8) == 1;
                String bodyHtml = "", bodyText = "";
                JSONArray attArr = null;
                String encBody = c.getString(10);
                if (hasBody && encBody != null && !encBody.isEmpty()) {
                    JSONObject bObj = new JSONObject(decryptCompressedUtf8(encBody));
                    bodyHtml = bObj.optString("bodyHtml", "");
                    bodyText = bObj.optString("bodyText", "");
                    attArr = bObj.optJSONArray("attachments");
                }
                return new CachedMailMessage(
                        c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                        hdr.optString("subject", "(Không tiêu đề)"),
                        hdr.optString("from", ""), hdr.optString("to", ""), hdr.optString("cc", ""),
                        hdr.optString("snippet", ""), hdr.optString("dateDisplay", ""),
                        c.getLong(4), c.getInt(5) == 1, c.getInt(6) == 1, c.getInt(7) == 1,
                        hdr.optString("repliedBy", ""), hdr.optString("bgdStatus", ""),
                        hasBody, bodyHtml, bodyText, attArr
                );
            }
        } catch (GeneralSecurityException | IOException | JSONException ignored) {}
        return null;
    }

    public synchronized int getUnreadCachedMailCount15d(Context ctx, String rawAccount) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM company_mail_15d WHERE account_key = ? AND folder = 'INBOX' AND is_read = 0 AND date_epoch_ms >= ?",
                new String[]{buildAccountKey(rawAccount), String.valueOf(computeMailCutoffEpochMs(ctx))})) {
            if (c != null && c.moveToFirst()) return c.getInt(0);
        }
        return 0;
    }

    public synchronized int getTotalCachedMailBodiesCount15d(Context ctx, String rawAccount) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM company_mail_15d WHERE account_key = ? AND has_body = 1 AND date_epoch_ms >= ?",
                new String[]{buildAccountKey(rawAccount), String.valueOf(computeMailCutoffEpochMs(ctx))})) {
            if (c != null && c.moveToFirst()) return c.getInt(0);
        }
        return 0;
    }

    // =========================================================================
    // 3. Danh Ba MST / Ma DVQHNS Cuc Bo (Vong doi Tam 1 Thang = 30 Ngay)
    // =========================================================================

    public synchronized void cacheTaxProfile30d(StaffModels.TaxLookupResult res) {
        if (res == null || !res.ok || res.normalizedTaxId.isEmpty() || res.companyNameUpper.isEmpty()) return;
        cacheRawTaxEntry30d(res.codeKind, res.normalizedTaxId, res.companyNameUpper,
                res.registeredAddress, res.representative, res.taxStatus);
    }

    public synchronized void cacheRawTaxEntry30d(String codeKind, String normalizedTaxId, String companyNameUpper,
                                                 String registeredAddress, String representative, String taxStatus) {
        String cleanTax = StaffModels.normalizeTaxOrDvqhns(normalizedTaxId);
        String cleanComp = StaffModels.normalizeNfc(companyNameUpper).toUpperCase(Locale.getDefault());
        if (cleanTax.isEmpty() || cleanComp.isEmpty()) return;
        try {
            long now = System.currentTimeMillis();
            JSONObject obj = new JSONObject();
            obj.put("kind", (codeKind == null || codeKind.isEmpty()) ? (cleanTax.length() == 7 ? "DVQHNS" : "MST") : codeKind);
            obj.put("code", cleanTax);
            obj.put("companyNameUpper", cleanComp);
            obj.put("registeredAddress", StaffModels.normalizeNfc(registeredAddress));
            obj.put("representative", StaffModels.normalizeNfc(representative));
            obj.put("taxStatus", (taxStatus == null || taxStatus.isEmpty()) ? "ACTIVE" : taxStatus);

            ContentValues cv = new ContentValues();
            cv.put("tax_code", cleanTax);
            cv.put("code_kind", obj.optString("kind", "MST"));
            cv.put("enc_profile_json", encryptCompressedUtf8(obj.toString()));
            cv.put("updated_epoch_ms", now);
            cv.put("expires_epoch_ms", now + StaffConfig.RESOURCE_CACHE_TTL_MS);
            getWritableDatabase().insertWithOnConflict("tax_directory_30d", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (JSONException | GeneralSecurityException | IOException ignored) {}
    }

    public synchronized StaffModels.TaxLookupResult lookupCachedTaxProfile30d(String normalizedCode, boolean isEn) {
        String clean = StaffModels.normalizeTaxOrDvqhns(normalizedCode);
        if (clean.isEmpty()) return null;
        long now = System.currentTimeMillis();
        try (Cursor c = getReadableDatabase().query("tax_directory_30d",
                new String[]{"enc_profile_json", "expires_epoch_ms"},
                "tax_code = ?", new String[]{clean}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                if (now > c.getLong(1)) {
                    getWritableDatabase().delete("tax_directory_30d", "tax_code = ?", new String[]{clean});
                    return null;
                }
                JSONObject obj = new JSONObject(decryptCompressedUtf8(c.getString(0)));
                return new StaffModels.TaxLookupResult(
                        true, false, true,
                        obj.optString("kind", "MST"),
                        obj.optString("code", clean),
                        obj.optString("companyNameUpper", ""),
                        obj.optString("registeredAddress", ""),
                        obj.optString("representative", ""),
                        obj.optString("taxStatus", "ACTIVE"),
                        "LOCAL_30D_VAULT",
                        isEn ? "Loaded instantly from 30-day local workstation cache."
                                : "Đã điền tức thì từ bộ nhớ đệm 30 ngày trên điện thoại."
                );
            }
        } catch (GeneralSecurityException | IOException | JSONException ignored) {}
        return null;
    }

    // =========================================================================
    // 4. Hang doi Thao tac Ngoai tuyen (Offline Outbox Queue)
    // =========================================================================

    public synchronized String enqueueOfflineOutboxAction(
            String rawAccount, String entityCode, String actionName,
            JSONObject payloadJson, String optionalBlobCacheKey)
            throws IOException, GeneralSecurityException, JSONException {

        String idemKey = "IDEM96-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase(Locale.US);
        JSONObject copy = payloadJson != null ? new JSONObject(payloadJson.toString()) : new JSONObject();
        copy.put("clientIdempotencyKey", idemKey);

        ContentValues cv = new ContentValues();
        cv.put("idempotency_key", idemKey);
        cv.put("account_key", buildAccountKey(rawAccount));
        cv.put("entity_code", LegalInfo.normalizeEntityCode(entityCode));
        cv.put("action_name", safeTrim(actionName));
        cv.put("enc_payload_json", encryptCompressedUtf8(copy.toString()));
        cv.put("blob_cache_key", safeTrim(optionalBlobCacheKey));
        cv.put("created_epoch_ms", System.currentTimeMillis());
        cv.put("retry_count", 0);
        cv.put("last_error", "");

        getWritableDatabase().insertOrThrow("offline_outbox_queue", null, cv);
        return idemKey;
    }

    public synchronized List<OutboxActionRecord> listPendingOutboxActions(String rawAccount) {
        List<OutboxActionRecord> out = new ArrayList<OutboxActionRecord>();
        try (Cursor c = getReadableDatabase().query("offline_outbox_queue",
                new String[]{"row_id", "idempotency_key", "account_key", "entity_code",
                        "action_name", "enc_payload_json", "blob_cache_key", "created_epoch_ms", "retry_count"},
                "account_key = ?", new String[]{buildAccountKey(rawAccount)}, null, null, "row_id ASC")) {
            while (c != null && c.moveToNext()) {
                try {
                    JSONObject payload = new JSONObject(decryptCompressedUtf8(c.getString(5)));
                    out.add(new OutboxActionRecord(c.getLong(0), c.getString(1), c.getString(2),
                            c.getString(3), c.getString(4), payload, c.getString(6), c.getLong(7), c.getInt(8)));
                } catch (GeneralSecurityException | IOException | JSONException corruptedRow) {
                    getWritableDatabase().delete("offline_outbox_queue", "row_id = ?",
                            new String[]{String.valueOf(c.getLong(0))});
                }
            }
        }
        return out;
    }

    public synchronized int getPendingOutboxCount(String rawAccount) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM offline_outbox_queue WHERE account_key = ?",
                new String[]{buildAccountKey(rawAccount)})) {
            if (c != null && c.moveToFirst()) return c.getInt(0);
        }
        return 0;
    }

    public synchronized void removeOutboxAction(long rowId) {
        getWritableDatabase().delete("offline_outbox_queue", "row_id = ?", new String[]{String.valueOf(rowId)});
    }

    public synchronized void markOutboxRetryError(long rowId, String errorMsg) {
        getWritableDatabase().execSQL(
                "UPDATE offline_outbox_queue SET retry_count = retry_count + 1, last_error = ? WHERE row_id = ?",
                new Object[]{safeTrim(errorMsg), rowId});
    }

    // =========================================================================
    // 5. Bao Tri Dinh Ky (Mail > 15 Ngay & Tai Nguyen > 30 Ngay) + Thu Hoi Tu Xa
    // =========================================================================

    public synchronized VaultCleanupSummary purgeExpiredMail15dAndResources30d(Context ctx) {
        long now = System.currentTimeMillis();
        long mailCutoffMs = computeMailCutoffEpochMs(ctx);
        SQLiteDatabase db = getWritableDatabase();

        int purgedMails = db.delete("company_mail_15d",
                "date_epoch_ms < ? OR expires_epoch_ms < ?",
                new String[]{String.valueOf(mailCutoffMs), String.valueOf(now)});
        db.delete("company_mailboxes_15d", "expires_epoch_ms < ?", new String[]{String.valueOf(now)});
        int purgedSnaps = db.delete("erp_snapshots_30d", "expires_epoch_ms < ?", new String[]{String.valueOf(now)});
        int purgedTax = db.delete("tax_directory_30d", "expires_epoch_ms < ?", new String[]{String.valueOf(now)});
        int purgedBlobs = invokeBlobCachePurge30dQuietly(ctx);

        return new VaultCleanupSummary(purgedMails, purgedSnaps, purgedTax, purgedBlobs);
    }

    private static int invokeBlobCachePurge30dQuietly(Context ctx) {
        if (ctx == null) return 0;
        try {
            Class<?> blobCls = Class.forName("com.annguyen.staff.ResourceBlobCacheV96");
            Method sweep = blobCls.getMethod("purgeExpiredResources30d", Context.class);
            Object res = sweep.invoke(null, ctx.getApplicationContext());
            return (res instanceof Integer) ? (Integer) res : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public synchronized void wipeAccountVault(Context ctx, String rawAccount) {
        String accKey = buildAccountKey(rawAccount);
        SQLiteDatabase db = getWritableDatabase();
        db.delete("erp_snapshots_30d", "account_key = ?", new String[]{accKey});
        db.delete("company_mailboxes_15d", "account_key = ?", new String[]{accKey});
        db.delete("company_mail_15d", "account_key = ?", new String[]{accKey});
        db.delete("offline_outbox_queue", "account_key = ?", new String[]{accKey});

        if (ctx != null) {
            try {
                Class<?> blobCls = Class.forName("com.annguyen.staff.ResourceBlobCacheV96");
                Method wipeBlobs = blobCls.getMethod("wipeAccountBlobs", Context.class, String.class);
                wipeBlobs.invoke(null, ctx.getApplicationContext(), rawAccount);
            } catch (Throwable ignored) {
                File fallbackDir = new File(ctx.getFilesDir(), "anm_v96_blob_cache_30d");
                if (fallbackDir.isDirectory()) {
                    File[] files = fallbackDir.listFiles();
                    if (files != null) {
                        for (File f : files) {
                            if (f != null && f.isFile()) f.delete();
                        }
                    }
                }
            }
        }
    }
}
