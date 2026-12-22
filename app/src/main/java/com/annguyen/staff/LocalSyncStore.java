package com.annguyen.staff;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Kho luu tru cuc bo Offline-First ma hoa phan cung AndroidKeyStore (AES-256-GCM) - v1.6.0 Build 8:
 * - Luu Snapshot 3 phan khu (EXEC_DUAL, CSTECH, ACCOUNTING) tach biet theo Tai khoan + Phap nhan.
 * - Doi chieu ma bam SHA-256 (data_hash) de chi tai du lieu khi Google Sheets tren may chu thay doi.
 * - Luu Danh ba MST / Ma DVQHNS va Hang doi thao tac ngoai tuyen (pending_outbox + file blob ma hoa).
 */
public final class LocalSyncStore extends SQLiteOpenHelper {

    public static final String SCOPE_EXEC_DUAL = "EXEC_DUAL";
    public static final String SCOPE_PREFIX_CSTECH = "CSTECH:";
    public static final String SCOPE_PREFIX_ACCOUNTING = "ACCOUNTING:";

    public static final String OUTBOX_SUBMIT_REQUEST = "staff_submit_or_escalate_request";
    public static final String OUTBOX_UPLOAD_VOUCHER = "staff_upload_customer_voucher";
    public static final String OUTBOX_RECONCILE_BANK = "staff_reconcile_bank_tx";
    public static final String OUTBOX_PUSH_EINVOICE = "staff_push_einvoice_kct_draft";

    private static final String DB_NAME = "annguyen_staff_local_vault_v16.db";
    private static final int DB_VERSION = 1;

    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String VAULT_KEY_ALIAS = "annguyen_staff_local_db_aes256_v16";
    private static final String AES_GCM_MODE = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final String OUTBOX_BLOB_DIR = "anm_outbox_blobs";

    private static volatile LocalSyncStore sInstance;

    public static final class CachedSnapshotRecord {
        public final String scopeKey;
        public final String dataHash;
        public final JSONObject payloadJson;
        public final String updatedHm;
        public final long updatedEpochMs;
        public final long verifiedEpochMs;

        public CachedSnapshotRecord(
                String scopeKey,
                String dataHash,
                JSONObject payloadJson,
                String updatedHm,
                long updatedEpochMs,
                long verifiedEpochMs) {
            this.scopeKey = scopeKey;
            this.dataHash = dataHash == null ? "" : dataHash;
            this.payloadJson = payloadJson;
            this.updatedHm = updatedHm == null ? "" : updatedHm;
            this.updatedEpochMs = updatedEpochMs;
            this.verifiedEpochMs = verifiedEpochMs;
        }
    }

    public static final class OutboxEntry {
        public final long rowId;
        public final String idempotencyKey;
        public final String accountKey;
        public final String entityCode;
        public final String actionType;
        public final JSONObject payloadJson;
        public final String attachmentBlobName;
        public final long createdEpochMs;
        public final int retryCount;

        public OutboxEntry(
                long rowId,
                String idempotencyKey,
                String accountKey,
                String entityCode,
                String actionType,
                JSONObject payloadJson,
                String attachmentBlobName,
                long createdEpochMs,
                int retryCount) {
            this.rowId = rowId;
            this.idempotencyKey = idempotencyKey;
            this.accountKey = accountKey;
            this.entityCode = entityCode;
            this.actionType = actionType;
            this.payloadJson = payloadJson;
            this.attachmentBlobName = attachmentBlobName == null ? "" : attachmentBlobName;
            this.createdEpochMs = createdEpochMs;
            this.retryCount = retryCount;
        }
    }

    private LocalSyncStore(Context ctx) {
        super(ctx.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    public static synchronized LocalSyncStore getInstance(Context ctx) {
        if (sInstance == null) {
            sInstance = new LocalSyncStore(ctx);
        }
        return sInstance;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS workspace_snapshots ("
                + "account_key TEXT NOT NULL, "
                + "scope_key TEXT NOT NULL, "
                + "data_hash TEXT NOT NULL, "
                + "enc_json TEXT NOT NULL, "
                + "updated_hm TEXT NOT NULL, "
                + "updated_epoch_ms INTEGER NOT NULL, "
                + "verified_epoch_ms INTEGER NOT NULL, "
                + "PRIMARY KEY (account_key, scope_key))");

        db.execSQL("CREATE TABLE IF NOT EXISTS tax_directory_cache ("
                + "tax_code TEXT PRIMARY KEY, "
                + "code_kind TEXT NOT NULL, "
                + "enc_json TEXT NOT NULL, "
                + "updated_epoch_ms INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE IF NOT EXISTS pending_outbox ("
                + "row_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "idempotency_key TEXT NOT NULL UNIQUE, "
                + "account_key TEXT NOT NULL, "
                + "entity_code TEXT NOT NULL, "
                + "action_type TEXT NOT NULL, "
                + "enc_payload TEXT NOT NULL, "
                + "blob_name TEXT NOT NULL, "
                + "created_epoch_ms INTEGER NOT NULL, "
                + "retry_count INTEGER NOT NULL DEFAULT 0, "
                + "last_error TEXT NOT NULL DEFAULT '')");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        onCreate(db);
    }

    public static String buildAccountKey(String rawAccount) {
        String norm = SecureSessionStore.normalizeAccountId(rawAccount);
        if (norm.isEmpty()) {
            return "ANON";
        }
        String hex = StaffConfig.sha256HexUpper(
                ("ANM-LOCAL-VAULT-V16|" + norm).getBytes(StandardCharsets.UTF_8)
        );
        return hex.length() >= 32 ? hex.substring(0, 32) : hex;
    }

    public static String scopeCsTech(String entityCode) {
        return SCOPE_PREFIX_CSTECH + LegalInfo.normalizeEntityCode(entityCode);
    }

    public static String scopeAccounting(String entityCode) {
        return SCOPE_PREFIX_ACCOUNTING + LegalInfo.normalizeEntityCode(entityCode);
    }

    private static SecretKey getOrCreateVaultAesKey() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
        ks.load(null);
        Key existing = ks.getKey(VAULT_KEY_ALIAS, null);
        if (existing instanceof SecretKey) {
            return (SecretKey) existing;
        }
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                VAULT_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }

    private static void resetCorruptedVaultKeyQuietly() {
        try {
            KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(VAULT_KEY_ALIAS)) {
                ks.deleteEntry(VAULT_KEY_ALIAS);
            }
        } catch (GeneralSecurityException | IOException ignored) {
        }
    }

    private static byte[] encryptBytesHardware(byte[] plain) throws GeneralSecurityException, IOException {
        try {
            return doEncryptBytes(plain);
        } catch (GeneralSecurityException firstErr) {
            resetCorruptedVaultKeyQuietly();
            return doEncryptBytes(plain);
        }
    }

    private static byte[] doEncryptBytes(byte[] plain) throws GeneralSecurityException, IOException {
        Cipher cipher = Cipher.getInstance(AES_GCM_MODE);
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateVaultAesKey());
        byte[] iv = cipher.getIV();
        byte[] ct = cipher.doFinal(plain);
        byte[] combined = new byte[1 + iv.length + ct.length];
        combined[0] = (byte) iv.length;
        System.arraycopy(iv, 0, combined, 1, iv.length);
        System.arraycopy(ct, 0, combined, 1 + iv.length, ct.length);
        return combined;
    }

    private static byte[] decryptBytesHardware(byte[] combined) throws GeneralSecurityException, IOException {
        if (combined == null || combined.length < 16) {
            throw new GeneralSecurityException("Invalid encrypted local blob.");
        }
        int ivLen = combined[0] & 0xFF;
        if (ivLen < 12 || ivLen > 16 || combined.length <= 1 + ivLen) {
            throw new GeneralSecurityException("Corrupted GCM IV header.");
        }
        byte[] iv = new byte[ivLen];
        byte[] ct = new byte[combined.length - 1 - ivLen];
        System.arraycopy(combined, 1, iv, 0, ivLen);
        System.arraycopy(combined, 1 + ivLen, ct, 0, ct.length);
        Cipher cipher = Cipher.getInstance(AES_GCM_MODE);
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateVaultAesKey(), new GCMParameterSpec(GCM_TAG_BITS, iv));
        return cipher.doFinal(ct);
    }

    private static String encryptText(String plainText) throws GeneralSecurityException, IOException {
        byte[] enc = encryptBytesHardware(plainText.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(enc, Base64.NO_WRAP);
    }

    private static String decryptText(String b64Cipher) throws GeneralSecurityException, IOException {
        byte[] raw = Base64.decode(b64Cipher, Base64.NO_WRAP);
        return new String(decryptBytesHardware(raw), StandardCharsets.UTF_8);
    }

    public synchronized void saveSnapshot(
            String rawAccount,
            String scopeKey,
            String dataHash,
            JSONObject canonicalJson,
            String updatedHm) {
        if (canonicalJson == null || scopeKey == null || scopeKey.isEmpty()) {
            return;
        }
        try {
            long now = System.currentTimeMillis();
            String accKey = buildAccountKey(rawAccount);
            String cleanHash = (dataHash == null || dataHash.trim().isEmpty())
                    ? StaffConfig.sha256HexUpper(canonicalJson.toString().getBytes(StandardCharsets.UTF_8))
                    : dataHash.trim().toUpperCase(Locale.US);

            ContentValues cv = new ContentValues();
            cv.put("account_key", accKey);
            cv.put("scope_key", scopeKey);
            cv.put("data_hash", cleanHash);
            cv.put("enc_json", encryptText(canonicalJson.toString()));
            cv.put("updated_hm", updatedHm == null ? "" : updatedHm);
            cv.put("updated_epoch_ms", now);
            cv.put("verified_epoch_ms", now);

            getWritableDatabase().insertWithOnConflict(
                    "workspace_snapshots", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (GeneralSecurityException | IOException ignored) {
        }
    }

    public synchronized void touchSnapshotVerifiedNow(String rawAccount, String scopeKey) {
        if (scopeKey == null || scopeKey.isEmpty()) {
            return;
        }
        ContentValues cv = new ContentValues();
        cv.put("verified_epoch_ms", System.currentTimeMillis());
        getWritableDatabase().update(
                "workspace_snapshots",
                cv,
                "account_key = ? AND scope_key = ?",
                new String[]{buildAccountKey(rawAccount), scopeKey}
        );
    }

    public synchronized String getStoredSnapshotHash(String rawAccount, String scopeKey) {
        Cursor c = null;
        try {
            c = getReadableDatabase().query(
                    "workspace_snapshots",
                    new String[]{"data_hash"},
                    "account_key = ? AND scope_key = ?",
                    new String[]{buildAccountKey(rawAccount), scopeKey},
                    null, null, null
            );
            if (c != null && c.moveToFirst()) {
                String val = c.getString(0);
                return val == null ? "" : val;
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return "";
    }

    public synchronized int getSavedSnapshotCountForAccount(String rawAccount) {
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery(
                    "SELECT COUNT(*) FROM workspace_snapshots WHERE account_key = ?",
                    new String[]{buildAccountKey(rawAccount)}
            );
            if (c != null && c.moveToFirst()) {
                return c.getInt(0);
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return 0;
    }

    public synchronized CachedSnapshotRecord loadSnapshot(String rawAccount, String scopeKey) {
        Cursor c = null;
        try {
            c = getReadableDatabase().query(
                    "workspace_snapshots",
                    new String[]{"data_hash", "enc_json", "updated_hm", "updated_epoch_ms", "verified_epoch_ms"},
                    "account_key = ? AND scope_key = ?",
                    new String[]{buildAccountKey(rawAccount), scopeKey},
                    null, null, null
            );
            if (c != null && c.moveToFirst()) {
                String hash = c.getString(0);
                String enc = c.getString(1);
                String hm = c.getString(2);
                long updMs = c.getLong(3);
                long verMs = c.getLong(4);
                JSONObject json = new JSONObject(decryptText(enc));
                return new CachedSnapshotRecord(scopeKey, hash, json, hm, updMs, verMs);
            }
        } catch (GeneralSecurityException | IOException | JSONException corrupted) {
            getWritableDatabase().delete(
                    "workspace_snapshots",
                    "account_key = ? AND scope_key = ?",
                    new String[]{buildAccountKey(rawAccount), scopeKey}
            );
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return null;
    }

    public synchronized void cacheTaxProfile(StaffModels.TaxLookupResult res) {
        if (res == null || !res.ok || res.normalizedTaxId.isEmpty() || res.companyNameUpper.isEmpty()) {
            return;
        }
        cacheRawTaxDirectoryEntry(
                res.codeKind,
                res.normalizedTaxId,
                res.companyNameUpper,
                res.registeredAddress,
                res.representative,
                res.taxStatus
        );
    }

    public synchronized void cacheRawTaxDirectoryEntry(
            String codeKind,
            String normalizedTaxId,
            String companyNameUpper,
            String registeredAddress,
            String representative,
            String taxStatus) {
        String cleanTax = StaffModels.normalizeTaxOrDvqhns(normalizedTaxId);
        String cleanComp = StaffModels.normalizeNfc(companyNameUpper).toUpperCase(Locale.getDefault());
        if (cleanTax.isEmpty() || cleanComp.isEmpty()) {
            return;
        }
        try {
            JSONObject obj = new JSONObject();
            obj.put("kind", (codeKind == null || codeKind.isEmpty())
                    ? (cleanTax.length() == 7 ? "DVQHNS" : "MST") : codeKind);
            obj.put("code", cleanTax);
            obj.put("companyNameUpper", cleanComp);
            obj.put("registeredAddress", StaffModels.normalizeNfc(registeredAddress));
            obj.put("representative", StaffModels.normalizeNfc(representative));
            obj.put("taxStatus", (taxStatus == null || taxStatus.isEmpty()) ? "ACTIVE" : taxStatus);

            ContentValues cv = new ContentValues();
            cv.put("tax_code", cleanTax);
            cv.put("code_kind", obj.optString("kind", "MST"));
            cv.put("enc_json", encryptText(obj.toString()));
            cv.put("updated_epoch_ms", System.currentTimeMillis());
            getWritableDatabase().insertWithOnConflict(
                    "tax_directory_cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (JSONException | GeneralSecurityException | IOException ignored) {
        }
    }

    public synchronized StaffModels.TaxLookupResult lookupCachedTaxProfile(String normalizedCode, boolean isEn) {
        if (normalizedCode == null || normalizedCode.isEmpty()) {
            return null;
        }
        Cursor c = null;
        try {
            c = getReadableDatabase().query(
                    "tax_directory_cache",
                    new String[]{"enc_json"},
                    "tax_code = ?",
                    new String[]{normalizedCode},
                    null, null, null
            );
            if (c != null && c.moveToFirst()) {
                JSONObject obj = new JSONObject(decryptText(c.getString(0)));
                return new StaffModels.TaxLookupResult(
                        true,
                        false,
                        true,
                        obj.optString("kind", "MST"),
                        obj.optString("code", normalizedCode),
                        obj.optString("companyNameUpper", ""),
                        obj.optString("registeredAddress", ""),
                        obj.optString("representative", ""),
                        obj.optString("taxStatus", "ACTIVE"),
                        "LOCAL_ENCRYPTED_CACHE",
                        isEn ? "Retrieved instantly from local encrypted directory."
                                : "Đã điền tức thì từ Danh bạ mã hóa lưu cục bộ trên máy."
                );
            }
        } catch (GeneralSecurityException | IOException | JSONException ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return null;
    }

    public synchronized String enqueueOutboxAction(
            Context ctx,
            String rawAccount,
            String entityCode,
            String actionType,
            JSONObject payloadWithoutLargeBase64,
            String optionalLargeBase64) throws IOException, GeneralSecurityException, JSONException {

        String idemKey = "IDEM-" + UUID.randomUUID().toString()
                .replace("-", "").substring(0, 20).toUpperCase(Locale.US);
        JSONObject copy = new JSONObject(payloadWithoutLargeBase64.toString());
        copy.put("clientIdempotencyKey", idemKey);

        String blobName = "";
        if (optionalLargeBase64 != null && !optionalLargeBase64.isEmpty()) {
            File dir = new File(ctx.getFilesDir(), OUTBOX_BLOB_DIR);
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("Cannot create local encrypted outbox directory.");
            }
            blobName = idemKey + ".enc";
            File target = new File(dir, blobName);
            byte[] encBytes = encryptBytesHardware(optionalLargeBase64.getBytes(StandardCharsets.UTF_8));
            FileOutputStream fos = new FileOutputStream(target);
            try {
                fos.write(encBytes);
                fos.flush();
            } finally {
                fos.close();
            }
        }

        ContentValues cv = new ContentValues();
        cv.put("idempotency_key", idemKey);
        cv.put("account_key", buildAccountKey(rawAccount));
        cv.put("entity_code", LegalInfo.normalizeEntityCode(entityCode));
        cv.put("action_type", actionType);
        cv.put("enc_payload", encryptText(copy.toString()));
        cv.put("blob_name", blobName);
        cv.put("created_epoch_ms", System.currentTimeMillis());
        cv.put("retry_count", 0);
        cv.put("last_error", "");

        getWritableDatabase().insertOrThrow("pending_outbox", null, cv);
        return idemKey;
    }

    public synchronized String readOutboxEncryptedBlobBase64(Context ctx, String blobName)
            throws IOException, GeneralSecurityException {
        if (blobName == null || blobName.isEmpty()) {
            return "";
        }
        File f = new File(new File(ctx.getFilesDir(), OUTBOX_BLOB_DIR), blobName);
        if (!f.isFile()) {
            throw new IOException("Missing queued voucher file: " + blobName);
        }
        FileInputStream fis = new FileInputStream(f);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[16384];
            int r;
            while ((r = fis.read(buf)) != -1) {
                bos.write(buf, 0, r);
            }
        } finally {
            fis.close();
        }
        return new String(decryptBytesHardware(bos.toByteArray()), StandardCharsets.UTF_8);
    }

    public synchronized List<OutboxEntry> listPendingOutbox(String rawAccount) {
        List<OutboxEntry> list = new ArrayList<OutboxEntry>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query(
                    "pending_outbox",
                    new String[]{"row_id", "idempotency_key", "account_key", "entity_code",
                            "action_type", "enc_payload", "blob_name", "created_epoch_ms", "retry_count"},
                    "account_key = ?",
                    new String[]{buildAccountKey(rawAccount)},
                    null, null, "row_id ASC"
            );
            while (c != null && c.moveToNext()) {
                try {
                    JSONObject payload = new JSONObject(decryptText(c.getString(5)));
                    list.add(new OutboxEntry(
                            c.getLong(0),
                            c.getString(1),
                            c.getString(2),
                            c.getString(3),
                            c.getString(4),
                            payload,
                            c.getString(6),
                            c.getLong(7),
                            c.getInt(8)
                    ));
                } catch (GeneralSecurityException | IOException | JSONException badRow) {
                    getWritableDatabase().delete("pending_outbox", "row_id = ?",
                            new String[]{String.valueOf(c.getLong(0))});
                }
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return list;
    }

    public synchronized int getPendingOutboxCount(String rawAccount) {
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery(
                    "SELECT COUNT(*) FROM pending_outbox WHERE account_key = ?",
                    new String[]{buildAccountKey(rawAccount)}
            );
            if (c != null && c.moveToFirst()) {
                return c.getInt(0);
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return 0;
    }

    public synchronized void removeOutboxEntry(Context ctx, OutboxEntry entry) {
        if (entry == null) {
            return;
        }
        getWritableDatabase().delete("pending_outbox", "row_id = ?", new String[]{String.valueOf(entry.rowId)});
        if (!entry.attachmentBlobName.isEmpty()) {
            File f = new File(new File(ctx.getFilesDir(), OUTBOX_BLOB_DIR), entry.attachmentBlobName);
            if (f.exists()) {
                f.delete();
            }
        }
    }

    public synchronized void markOutboxRetryFailed(long rowId, String errText) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("UPDATE pending_outbox SET retry_count = retry_count + 1, last_error = ? WHERE row_id = ?",
                new Object[]{errText == null ? "" : errText, rowId});
    }

    public synchronized void wipeAccountVault(Context ctx, String rawAccount) {
        String accKey = buildAccountKey(rawAccount);
        List<OutboxEntry> pending = listPendingOutbox(rawAccount);
        for (OutboxEntry e : pending) {
            removeOutboxEntry(ctx, e);
        }
        SQLiteDatabase db = getWritableDatabase();
        db.delete("workspace_snapshots", "account_key = ?", new String[]{accKey});
        db.delete("pending_outbox", "account_key = ?", new String[]{accKey});
    }
}
