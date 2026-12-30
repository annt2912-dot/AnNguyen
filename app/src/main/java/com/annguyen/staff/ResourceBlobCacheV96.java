package com.annguyen.staff;

import android.content.Context;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Kho luu tam Tep Tai Nguyen Nhi Phan Ma Hoa AES-256-GCM Vong Doi 1 Thang / 30 Ngay (Phan 3.2 - v2.0.0):
 * - Luu tam ma hoa phan cung (AndroidKeyStore AES-256-GCM) cho toan bo tep tai nguyen nghiep vu:
 *   Hop dong (.pdf, .docx), Sao ke & BCTC (.xlsx, .xls, .csv), Ho so Thue/e-GP (.xml),
 *   Anh chung tu BBNT / Serial (.jpg, .png) va Tep dinh kem Email cong ty (@annguyenmed.vn).
 * - Vong doi tam 30 NGAY (1 THANG - StaffConfig.RESOURCE_CACHE_TTL_MS):
 *   + Mo lai tep da tai trong vong 30 ngay: Giai ma tren RAM tuc thi (0 KB tai lai, mo duoc ca khi mat song).
 *   + Doi chieu ma bam SHA-256 voi may chu: Neu may chu bao notModified -> gia han them 30 ngay.
 *   + Tu dong quet don tep het han > 30 ngay moi 4 tieng va gioi han tran LRU 240 MB bao ve bo nho may.
 * - Tach rieng vung staging ma hoa cho Hang doi Ngoai tuyen (anm_v96_outbox_blobs) khong bi xoa boi LRU.
 */
public final class ResourceBlobCacheV96 {

    private static final String CACHE_DIR_30D = "anm_v96_blob_cache_30d";
    private static final String OUTBOX_DIR = "anm_v96_outbox_blobs";
    private static final String EXT_DATA = ".enc";
    private static final String EXT_META = ".meta";

    private static final long MAX_SINGLE_RESOURCE_BYTES = 24L * 1024L * 1024L; // 24 MB / tep
    private static final long MAX_TOTAL_CACHE_BYTES = 240L * 1024L * 1024L;    // Tran LRU 240 MB
    private static final long VIEWER_TEMP_MAX_AGE_MS = 2L * 60L * 60L * 1000L; // Don tep xem tam > 2h

    private ResourceBlobCacheV96() {}

    public static final class CachedResourceMeta {
        public final String storageId;
        public final String accountKey;
        public final String resourceKey;
        public final String fileName;
        public final String mimeType;
        public final String sha256HexUpper;
        public final long rawSizeBytes;
        public final long cachedEpochMs;
        public final long lastAccessedEpochMs;
        public final long expiresEpochMs;

        public CachedResourceMeta(
                String storageId,
                String accountKey,
                String resourceKey,
                String fileName,
                String mimeType,
                String sha256HexUpper,
                long rawSizeBytes,
                long cachedEpochMs,
                long lastAccessedEpochMs,
                long expiresEpochMs) {
            this.storageId = safe(storageId);
            this.accountKey = safe(accountKey);
            this.resourceKey = safe(resourceKey);
            this.fileName = sanitizeDisplayFileName(fileName);
            this.mimeType = safe(mimeType).isEmpty()
                    ? ApkFileProvider.guessMimeTypeFromFileName(this.fileName)
                    : safe(mimeType);
            this.sha256HexUpper = safe(sha256HexUpper).toUpperCase(Locale.US);
            this.rawSizeBytes = Math.max(0L, rawSizeBytes);
            this.cachedEpochMs = cachedEpochMs;
            this.lastAccessedEpochMs = lastAccessedEpochMs;
            this.expiresEpochMs = expiresEpochMs;
        }

        public boolean isExpiredNow() {
            return System.currentTimeMillis() > expiresEpochMs;
        }

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("storageId", storageId);
            o.put("accountKey", accountKey);
            o.put("resourceKey", resourceKey);
            o.put("fileName", fileName);
            o.put("mimeType", mimeType);
            o.put("sha256HexUpper", sha256HexUpper);
            o.put("rawSizeBytes", rawSizeBytes);
            o.put("cachedEpochMs", cachedEpochMs);
            o.put("lastAccessedEpochMs", lastAccessedEpochMs);
            o.put("expiresEpochMs", expiresEpochMs);
            return o;
        }

        public static CachedResourceMeta fromJson(JSONObject src) {
            if (src == null) return null;
            return new CachedResourceMeta(
                    src.optString("storageId", ""),
                    src.optString("accountKey", ""),
                    src.optString("resourceKey", ""),
                    src.optString("fileName", "document.bin"),
                    src.optString("mimeType", ""),
                    src.optString("sha256HexUpper", ""),
                    src.optLong("rawSizeBytes", 0L),
                    src.optLong("cachedEpochMs", 0L),
                    src.optLong("lastAccessedEpochMs", 0L),
                    src.optLong("expiresEpochMs", 0L)
            );
        }
    }

    public static final class CacheStats {
        public final int activeFileCount;
        public final long totalEncryptedBytes;

        public CacheStats(int activeFileCount, long totalEncryptedBytes) {
            this.activeFileCount = activeFileCount;
            this.totalEncryptedBytes = totalEncryptedBytes;
        }
    }

    // =========================================================================
    // Dinh danh Khoa Tai Nguyen Chuan Hoa (Drive / Mail Attachment / ERP Artifact)
    // =========================================================================

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    public static String buildDriveResourceKey(String driveFileId) {
        return "DRV:" + safe(driveFileId);
    }

    public static String buildMailAttachmentKey(String mailboxEmail, String messageId, String attachmentId) {
        return "MAILATT:" + safe(mailboxEmail).toLowerCase(Locale.US)
                + "|" + safe(messageId)
                + "|" + safe(attachmentId);
    }

    public static String buildCustomResourceKey(String category, String referenceId) {
        return "RES:" + safe(category).toUpperCase(Locale.US) + ":" + safe(referenceId);
    }

    private static String computeStorageId(String rawAccount, String resourceKey) {
        String accKey = StaffLocalVaultDbV96.buildAccountKey(rawAccount);
        String digest = StaffConfig.sha256HexUpper(
                ("ANM-BLOB30D|" + accKey + "|" + safe(resourceKey)).getBytes(StandardCharsets.UTF_8)
        );
        String shortAcc = accKey.length() >= 12 ? accKey.substring(0, 12) : accKey;
        String shortRes = digest.length() >= 28 ? digest.substring(0, 28) : digest;
        return shortAcc + "_" + shortRes;
    }

    private static File ensureDir(Context ctx, String subDirName) throws IOException {
        File dir = new File(ctx.getFilesDir(), subDirName);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Cannot initialize local encrypted cache directory.");
        }
        return dir;
    }

    public static String sanitizeDisplayFileName(String rawName) {
        String clean = safe(rawName).replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (clean.contains("..")) {
            clean = clean.replace("..", "_");
        }
        if (clean.isEmpty()) {
            return "AnNguyen_Document.bin";
        }
        if (clean.length() > 96) {
            int dot = clean.lastIndexOf('.');
            if (dot > 0 && clean.length() - dot <= 8) {
                String ext = clean.substring(dot);
                clean = clean.substring(0, 88) + ext;
            } else {
                clean = clean.substring(0, 96);
            }
        }
        return clean;
    }

    private static byte[] readAllFileBytes(File f) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(f.length(), 65536L));
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
        }
        return bos.toByteArray();
    }

    private static void writeAllFileBytes(File f, byte[] data) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(f, false)) {
            fos.write(data);
            fos.flush();
        }
    }

    private static void writeEncryptedMetaQuietly(File metaFile, CachedResourceMeta meta)
            throws IOException, GeneralSecurityException, JSONException {
        byte[] plainJson = meta.toJson().toString().getBytes(StandardCharsets.UTF_8);
        byte[] enc = StaffLocalVaultDbV96.encryptRawBytesHardware(plainJson);
        writeAllFileBytes(metaFile, enc);
    }

    private static CachedResourceMeta readEncryptedMetaQuietly(File metaFile) {
        if (metaFile == null || !metaFile.isFile()) return null;
        try {
            byte[] enc = readAllFileBytes(metaFile);
            byte[] plain = StaffLocalVaultDbV96.decryptRawBytesHardware(enc);
            return CachedResourceMeta.fromJson(new JSONObject(new String(plain, StandardCharsets.UTF_8)));
        } catch (IOException | GeneralSecurityException | JSONException corrupted) {
            return null;
        }
    }

    private static void deletePairQuietly(File dir, String storageId) {
        if (dir == null || storageId == null || storageId.isEmpty()) return;
        File dataF = new File(dir, storageId + EXT_DATA);
        File metaF = new File(dir, storageId + EXT_META);
        if (dataF.exists()) dataF.delete();
        if (metaF.exists()) metaF.delete();
    }

    // =========================================================================
    // 1. Luu, Doc, Gia han & Xuat Xem Tai Nguyen Vong Doi 30 Ngay (1 Thang)
    // =========================================================================

    public static synchronized CachedResourceMeta putResourceBase64_30d(
            Context ctx,
            String rawAccount,
            String resourceKey,
            String fileName,
            String mimeType,
            String base64Payload,
            String optionalKnownSha256) throws IOException, GeneralSecurityException {
        if (base64Payload == null || base64Payload.trim().isEmpty()) {
            throw new IOException("Empty Base64 resource payload.");
        }
        byte[] plainBytes = StaffConfig.decodeFlexibleBase64(base64Payload.replaceAll("\\s+", ""));
        return putResource30d(ctx, rawAccount, resourceKey, fileName, mimeType, plainBytes, optionalKnownSha256);
    }

    public static synchronized CachedResourceMeta putResource30d(
            Context ctx,
            String rawAccount,
            String resourceKey,
            String fileName,
            String mimeType,
            byte[] plainBytes,
            String optionalKnownSha256) throws IOException, GeneralSecurityException {
        if (ctx == null || plainBytes == null || plainBytes.length == 0) {
            throw new IOException("Empty resource content.");
        }
        if (plainBytes.length > MAX_SINGLE_RESOURCE_BYTES) {
            throw new IOException("Resource exceeds 24 MB local cache safety limit.");
        }

        String computedSha = StaffConfig.sha256HexUpper(plainBytes);
        String expectedSha = safe(optionalKnownSha256).toUpperCase(Locale.US);
        if (expectedSha.length() == 64 && !expectedSha.equals(computedSha)) {
            throw new GeneralSecurityException("Resource SHA-256 integrity mismatch.");
        }

        File dir = ensureDir(ctx, CACHE_DIR_30D);
        String accKey = StaffLocalVaultDbV96.buildAccountKey(rawAccount);
        String storageId = computeStorageId(rawAccount, resourceKey);
        long now = System.currentTimeMillis();
        long exp = now + StaffConfig.RESOURCE_CACHE_TTL_MS;

        CachedResourceMeta meta = new CachedResourceMeta(
                storageId,
                accKey,
                resourceKey,
                fileName,
                mimeType,
                computedSha,
                plainBytes.length,
                now,
                now,
                exp
        );

        byte[] encData = StaffLocalVaultDbV96.encryptRawBytesHardware(plainBytes);
        writeAllFileBytes(new File(dir, storageId + EXT_DATA), encData);
        try {
            writeEncryptedMetaQuietly(new File(dir, storageId + EXT_META), meta);
        } catch (JSONException jEx) {
            deletePairQuietly(dir, storageId);
            throw new IOException("Failed to serialize resource cache metadata.");
        }

        enforceLruQuotaQuietly(dir, storageId);
        return meta;
    }

    public static synchronized CachedResourceMeta getCachedMetadata30d(
            Context ctx,
            String rawAccount,
            String resourceKey) {
        if (ctx == null || resourceKey == null || resourceKey.trim().isEmpty()) {
            return null;
        }
        File dir = new File(ctx.getFilesDir(), CACHE_DIR_30D);
        if (!dir.isDirectory()) return null;

        String storageId = computeStorageId(rawAccount, resourceKey);
        File dataF = new File(dir, storageId + EXT_DATA);
        File metaF = new File(dir, storageId + EXT_META);
        if (!dataF.isFile() || !metaF.isFile()) {
            deletePairQuietly(dir, storageId);
            return null;
        }

        CachedResourceMeta meta = readEncryptedMetaQuietly(metaF);
        if (meta == null || meta.isExpiredNow()) {
            deletePairQuietly(dir, storageId);
            return null;
        }
        return meta;
    }

    public static synchronized String getKnownSha256IfValid30d(
            Context ctx,
            String rawAccount,
            String resourceKey) {
        CachedResourceMeta meta = getCachedMetadata30d(ctx, rawAccount, resourceKey);
        return meta != null ? meta.sha256HexUpper : "";
    }

    public static synchronized void touchVerifiedNotModified30d(
            Context ctx,
            String rawAccount,
            String resourceKey) {
        if (ctx == null) return;
        File dir = new File(ctx.getFilesDir(), CACHE_DIR_30D);
        if (!dir.isDirectory()) return;

        String storageId = computeStorageId(rawAccount, resourceKey);
        File metaF = new File(dir, storageId + EXT_META);
        CachedResourceMeta old = readEncryptedMetaQuietly(metaF);
        if (old == null) return;

        long now = System.currentTimeMillis();
        CachedResourceMeta renewed = new CachedResourceMeta(
                old.storageId,
                old.accountKey,
                old.resourceKey,
                old.fileName,
                old.mimeType,
                old.sha256HexUpper,
                old.rawSizeBytes,
                old.cachedEpochMs,
                now,
                now + StaffConfig.RESOURCE_CACHE_TTL_MS
        );
        try {
            writeEncryptedMetaQuietly(metaF, renewed);
        } catch (IOException | GeneralSecurityException | JSONException ignored) {
        }
    }

    public static synchronized byte[] readDecryptedBytes30d(
            Context ctx,
            String rawAccount,
            String resourceKey) throws IOException, GeneralSecurityException {
        CachedResourceMeta meta = getCachedMetadata30d(ctx, rawAccount, resourceKey);
        if (meta == null) {
            return null;
        }
        File dir = new File(ctx.getFilesDir(), CACHE_DIR_30D);
        File dataF = new File(dir, meta.storageId + EXT_DATA);
        byte[] encBytes = readAllFileBytes(dataF);
        byte[] plainBytes = StaffLocalVaultDbV96.decryptRawBytesHardware(encBytes);

        String actualSha = StaffConfig.sha256HexUpper(plainBytes);
        if (!meta.sha256HexUpper.isEmpty() && !meta.sha256HexUpper.equalsIgnoreCase(actualSha)) {
            deletePairQuietly(dir, meta.storageId);
            throw new GeneralSecurityException("Cached resource SHA-256 verification failed.");
        }

        touchVerifiedNotModified30d(ctx, rawAccount, resourceKey);
        return plainBytes;
    }

    /**
     * Giai ma tep tai nguyen tu kho 30 ngay ra thu muc xem tam an toan cua ApkFileProvider
     * (`cacheDir/viewer_temp/`) de mo xem ngay bang ung dung PDF / Word / Excel / Anh hoac chia se Zalo.
     */
    public static synchronized File exportToScopedViewerFile(
            Context ctx,
            String rawAccount,
            String resourceKey) throws IOException, GeneralSecurityException {
        CachedResourceMeta meta = getCachedMetadata30d(ctx, rawAccount, resourceKey);
        if (meta == null) {
            return null;
        }
        byte[] plain = readDecryptedBytes30d(ctx, rawAccount, resourceKey);
        if (plain == null) {
            return null;
        }
        ApkFileProvider.cleanExpiredViewerTempFiles(ctx, VIEWER_TEMP_MAX_AGE_MS);
        File viewerDir = ApkFileProvider.getViewerTempDir(ctx);

        String shortPrefix = meta.sha256HexUpper.length() >= 8
                ? meta.sha256HexUpper.substring(0, 8) : "DOC";
        String cleanName = sanitizeDisplayFileName(meta.fileName);
        File out = new File(viewerDir, shortPrefix + "_" + cleanName);
        writeAllFileBytes(out, plain);
        return out;
    }

    public static synchronized CacheStats getAccountCacheStats30d(Context ctx, String rawAccount) {
        if (ctx == null) return new CacheStats(0, 0L);
        File dir = new File(ctx.getFilesDir(), CACHE_DIR_30D);
        if (!dir.isDirectory()) return new CacheStats(0, 0L);

        String accKey = StaffLocalVaultDbV96.buildAccountKey(rawAccount);
        long now = System.currentTimeMillis();
        int count = 0;
        long bytes = 0L;

        File[] files = dir.listFiles();
        if (files == null) return new CacheStats(0, 0L);
        for (File f : files) {
            if (f == null || !f.isFile() || !f.getName().endsWith(EXT_META)) continue;
            CachedResourceMeta meta = readEncryptedMetaQuietly(f);
            if (meta != null && accKey.equals(meta.accountKey) && now <= meta.expiresEpochMs) {
                File df = new File(dir, meta.storageId + EXT_DATA);
                if (df.isFile()) {
                    count++;
                    bytes += df.length();
                }
            }
        }
        return new CacheStats(count, bytes);
    }

    private static void enforceLruQuotaQuietly(File dir, String protectedStorageId) {
        File[] files = dir.listFiles();
        if (files == null) return;

        long totalBytes = 0L;
        List<CachedResourceMeta> activeMetas = new ArrayList<CachedResourceMeta>();
        long now = System.currentTimeMillis();

        for (File f : files) {
            if (f == null || !f.isFile() || !f.getName().endsWith(EXT_META)) continue;
            String name = f.getName();
            String sid = name.substring(0, name.length() - EXT_META.length());
            CachedResourceMeta meta = readEncryptedMetaQuietly(f);
            File dataF = new File(dir, sid + EXT_DATA);
            if (meta == null || !dataF.isFile() || now > meta.expiresEpochMs) {
                deletePairQuietly(dir, sid);
                continue;
            }
            totalBytes += dataF.length();
            activeMetas.add(meta);
        }

        if (totalBytes <= MAX_TOTAL_CACHE_BYTES) {
            return;
        }

        Collections.sort(activeMetas, new Comparator<CachedResourceMeta>() {
            @Override
            public int compare(CachedResourceMeta a, CachedResourceMeta b) {
                return Long.compare(a.lastAccessedEpochMs, b.lastAccessedEpochMs);
            }
        });

        for (CachedResourceMeta item : activeMetas) {
            if (totalBytes <= MAX_TOTAL_CACHE_BYTES) break;
            if (item.storageId.equals(protectedStorageId)) continue;
            File df = new File(dir, item.storageId + EXT_DATA);
            long len = df.isFile() ? df.length() : 0L;
            deletePairQuietly(dir, item.storageId);
            totalBytes -= len;
        }
    }

    // =========================================================================
    // 2. Vung Luu Ma Hoa Tep Dinh Kem Hang Doi Ngoai Tuyen (Offline Outbox Blobs)
    // =========================================================================

    public static synchronized String saveOutboxBinaryBlob(
            Context ctx,
            String rawAccount,
            byte[] plainBytes) throws IOException, GeneralSecurityException {
        if (ctx == null || plainBytes == null || plainBytes.length == 0) {
            return "";
        }
        File dir = ensureDir(ctx, OUTBOX_DIR);
        String accPrefix = StaffLocalVaultDbV96.buildAccountKey(rawAccount).substring(0, 12);
        String blobKey = accPrefix + "_OBX_"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 18).toUpperCase(Locale.US);
        byte[] enc = StaffLocalVaultDbV96.encryptRawBytesHardware(plainBytes);
        writeAllFileBytes(new File(dir, blobKey + EXT_DATA), enc);
        return blobKey;
    }

    public static synchronized String saveOutboxBase64Blob(
            Context ctx,
            String rawAccount,
            String base64Payload) throws IOException, GeneralSecurityException {
        if (base64Payload == null || base64Payload.trim().isEmpty()) {
            return "";
        }
        byte[] raw = StaffConfig.decodeFlexibleBase64(base64Payload.replaceAll("\\s+", ""));
        return saveOutboxBinaryBlob(ctx, rawAccount, raw);
    }

    public static synchronized byte[] readOutboxBinaryBlob(Context ctx, String blobKey)
            throws IOException, GeneralSecurityException {
        String cleanKey = safe(blobKey).replaceAll("[^A-Za-z0-9_-]", "");
        if (ctx == null || cleanKey.isEmpty()) {
            return new byte[0];
        }
        File f = new File(new File(ctx.getFilesDir(), OUTBOX_DIR), cleanKey + EXT_DATA);
        if (!f.isFile()) {
            throw new IOException("Queued offline attachment file not found.");
        }
        return StaffLocalVaultDbV96.decryptRawBytesHardware(readAllFileBytes(f));
    }

    public static synchronized String readOutboxBase64Blob(Context ctx, String blobKey)
            throws IOException, GeneralSecurityException {
        byte[] plain = readOutboxBinaryBlob(ctx, blobKey);
        return plain.length == 0 ? "" : Base64.encodeToString(plain, Base64.NO_WRAP);
    }

    public static synchronized void deleteOutboxBlob(Context ctx, String blobKey) {
        String cleanKey = safe(blobKey).replaceAll("[^A-Za-z0-9_-]", "");
        if (ctx == null || cleanKey.isEmpty()) return;
        File f = new File(new File(ctx.getFilesDir(), OUTBOX_DIR), cleanKey + EXT_DATA);
        if (f.exists()) f.delete();
    }

    // =========================================================================
    // 3. Don Dep Tu Dong Qua Han 30 Ngay & Xoa Trang Khi Thu Hoi Phien Tu Xa
    // =========================================================================

    public static synchronized int purgeExpiredResources30d(Context ctx) {
        if (ctx == null) return 0;
        ApkFileProvider.cleanExpiredViewerTempFiles(ctx, VIEWER_TEMP_MAX_AGE_MS);

        File dir = new File(ctx.getFilesDir(), CACHE_DIR_30D);
        if (!dir.isDirectory()) return 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;

        long now = System.currentTimeMillis();
        int purged = 0;

        for (File f : files) {
            if (f == null || !f.isFile()) continue;
            String name = f.getName();
            if (name.endsWith(EXT_META)) {
                String sid = name.substring(0, name.length() - EXT_META.length());
                CachedResourceMeta meta = readEncryptedMetaQuietly(f);
                File df = new File(dir, sid + EXT_DATA);
                if (meta == null || !df.isFile() || now > meta.expiresEpochMs) {
                    deletePairQuietly(dir, sid);
                    purged++;
                }
            } else if (name.endsWith(EXT_DATA)) {
                String sid = name.substring(0, name.length() - EXT_DATA.length());
                File mf = new File(dir, sid + EXT_META);
                if (!mf.isFile()) {
                    f.delete();
                    purged++;
                }
            }
        }
        return purged;
    }

    public static synchronized void wipeAccountBlobs(Context ctx, String rawAccount) {
        if (ctx == null) return;
        ApkFileProvider.cleanExpiredViewerTempFiles(ctx, 0L);

        String accKey = StaffLocalVaultDbV96.buildAccountKey(rawAccount);
        String shortPrefix = accKey.length() >= 12 ? (accKey.substring(0, 12) + "_") : (accKey + "_");

        File cacheDir = new File(ctx.getFilesDir(), CACHE_DIR_30D);
        if (cacheDir.isDirectory()) {
            File[] files = cacheDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f != null && f.isFile() && f.getName().startsWith(shortPrefix)) {
                        f.delete();
                    }
                }
            }
        }

        File outboxDir = new File(ctx.getFilesDir(), OUTBOX_DIR);
        if (outboxDir.isDirectory()) {
            File[] obFiles = outboxDir.listFiles();
            if (obFiles != null) {
                for (File f : obFiles) {
                    if (f != null && f.isFile() && f.getName().startsWith(shortPrefix)) {
                        f.delete();
                    }
                }
            }
        }
    }
}
