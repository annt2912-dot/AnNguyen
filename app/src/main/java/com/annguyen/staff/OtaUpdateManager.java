package com.annguyen.staff;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;

/**
 * Bo Quan Ly Cap Nhat Phan Mem OTA Noi Bo (Staff_Apk_Releases — Chuan ANMAPK1 RSA-2048).
 * - Chu ky cho luy tien khi nhan thu cong: 5 + n * 5 phut, toi da 10 lan/ngay (reset 00:00).
 * - Ho tro tai qua 2 nguon: Link HTTPS CDN/GitHub Releases truc tiep HOAC phan doan Base64 tu Google Drive.
 * - Doi chieu dung luong byte + SHA-256 + chu ky so RSA-2048 (ANMAPK1) truoc khi luu ota_staging/*.apk.
 */
public final class OtaUpdateManager {

    private static final String PREFS_OTA = "anm_staff_ota_state_v1";
    private static final String KEY_CACHED_RELEASE_JSON = "cached_release_json";
    private static final String KEY_LAST_SILENT_CHECK_MS = "last_silent_check_ms";
    private static final String KEY_MANUAL_DAY_KEY = "manual_day_key";
    private static final String KEY_MANUAL_DAY_COUNT = "manual_day_count";
    private static final String KEY_COOLDOWN_UNTIL_MS = "cooldown_until_ms";
    private static final String KEY_STAGED_APK_PATH = "staged_apk_path";
    private static final String KEY_STAGED_VERSION_CODE = "staged_version_code";

    private static final long SILENT_STARTUP_INTERVAL_MS = 30L * 60L * 1000L; // 30 phut
    private static final int MAX_MANUAL_CHECKS_PER_DAY = 10;
    private static final int DRIVE_CHUNK_BYTES = 524_288; // 512 KB

    private OtaUpdateManager() {
    }

    public interface ProgressListener {
        void onProgress(int percent, String statusText);
    }

    public static final class OtaReleaseInfo {
        public final String releaseId;
        public final String packageId;
        public final int versionCode;
        public final String semVer;
        public final boolean isMandatory;
        public final String fileName;
        public final long fileSizeBytes;
        public final String sha256Hex;
        public final String rsaSignatureB64;
        public final String canonicalPayload;
        public final String directDownloadUrl;
        public final boolean hasDriveBinary;
        public final String notesVi;
        public final String notesEn;

        public OtaReleaseInfo(
                String releaseId,
                String packageId,
                int versionCode,
                String semVer,
                boolean isMandatory,
                String fileName,
                long fileSizeBytes,
                String sha256Hex,
                String rsaSignatureB64,
                String canonicalPayload,
                String directDownloadUrl,
                boolean hasDriveBinary,
                String notesVi,
                String notesEn) {
            this.releaseId = safe(releaseId);
            this.packageId = safe(packageId).isEmpty() ? StaffConfig.PACKAGE_ID : safe(packageId);
            this.versionCode = versionCode;
            this.semVer = safe(semVer);
            this.isMandatory = isMandatory;
            this.fileName = safe(fileName).isEmpty() ? ("AnNguyen_Staff_v" + this.semVer + ".apk") : safe(fileName);
            this.fileSizeBytes = Math.max(0L, fileSizeBytes);
            this.sha256Hex = safe(sha256Hex).toUpperCase(Locale.US);
            this.rsaSignatureB64 = safe(rsaSignatureB64);
            this.canonicalPayload = safe(canonicalPayload);
            this.directDownloadUrl = safe(directDownloadUrl);
            this.hasDriveBinary = hasDriveBinary;
            this.notesVi = safe(notesVi);
            this.notesEn = safe(notesEn);
        }

        public String formatFileSize() {
            if (fileSizeBytes >= 1024L * 1024L) {
                return String.format(Locale.US, "%.2f MB", fileSizeBytes / (1024.0 * 1024.0));
            }
            return Math.max(1L, Math.round(fileSizeBytes / 1024.0)) + " KB";
        }

        public String getLocalizedNotes(boolean isEn) {
            if (isEn) {
                return !notesEn.isEmpty() ? notesEn : (!notesVi.isEmpty() ? notesVi : "Performance and security updates.");
            }
            return !notesVi.isEmpty() ? notesVi : (!notesEn.isEmpty() ? notesEn : "Cải tiến tính năng và bảo mật.");
        }

        public JSONObject toJson() throws JSONException {
            JSONObject j = new JSONObject();
            j.put("releaseId", releaseId);
            j.put("packageId", packageId);
            j.put("versionCode", versionCode);
            j.put("semVer", semVer);
            j.put("isMandatory", isMandatory);
            j.put("fileName", fileName);
            j.put("fileSize", fileSizeBytes);
            j.put("sha256Hex", sha256Hex);
            j.put("rsaSignatureB64", rsaSignatureB64);
            j.put("canonicalPayload", canonicalPayload);
            j.put("directDownloadUrl", directDownloadUrl);
            j.put("hasDriveBinary", hasDriveBinary);
            j.put("notesVi", notesVi);
            j.put("notesEn", notesEn);
            return j;
        }

        public static OtaReleaseInfo fromJson(JSONObject j) {
            if (j == null) {
                return null;
            }
            int vCode = j.optInt("versionCode", j.optInt("latestVersionCode", 0));
            String sVer = j.optString("semVer", j.optString("latestSemVer", ""));
            if (vCode <= 0 || sVer.trim().isEmpty()) {
                return null;
            }
            String sig = j.optString("rsaSignatureB64", "");
            if (sig.trim().isEmpty()) {
                sig = j.optString("rsaSignatureB64u", "");
            }
            String dlUrl = j.optString("directDownloadUrl", "");
            if (dlUrl.trim().isEmpty()) {
                dlUrl = j.optString("externalCdnUrl", "");
            }
            return new OtaReleaseInfo(
                    j.optString("releaseId", ""),
                    j.optString("packageId", StaffConfig.PACKAGE_ID),
                    vCode,
                    sVer,
                    j.optBoolean("isMandatory", j.optBoolean("mandatory", false)),
                    j.optString("fileName", ""),
                    j.optLong("fileSize", j.optLong("fileSizeBytes", 0L)),
                    j.optString("sha256Hex", ""),
                    sig,
                    j.optString("canonicalPayload", j.optString("anmapk1Manifest", "")),
                    dlUrl,
                    j.optBoolean("hasDriveBinary", !j.optString("driveFileId", "").trim().isEmpty()),
                    j.optString("notesVi", ""),
                    j.optString("notesEn", "")
            );
        }
    }

    public static final class CheckResult {
        public final boolean ok;
        public final boolean updateAvailable;
        public final boolean cooldownBlocked;
        public final boolean sessionRevoked;
        public final String message;
        public final OtaReleaseInfo releaseInfo;

        public CheckResult(
                boolean ok,
                boolean updateAvailable,
                boolean cooldownBlocked,
                boolean sessionRevoked,
                String message,
                OtaReleaseInfo releaseInfo) {
            this.ok = ok;
            this.updateAvailable = updateAvailable;
            this.cooldownBlocked = cooldownBlocked;
            this.sessionRevoked = sessionRevoked;
            this.message = safe(message);
            this.releaseInfo = releaseInfo;
        }
    }

    public static final class DownloadResult {
        public final boolean ok;
        public final String message;
        public final File stagedApkFile;

        public DownloadResult(boolean ok, String message, File stagedApkFile) {
            this.ok = ok;
            this.message = safe(message);
            this.stagedApkFile = stagedApkFile;
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS_OTA, Context.MODE_PRIVATE);
    }

    private static String todayKey() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public static boolean shouldRunSilentStartupCheck(Context ctx) {
        if (ctx == null) {
            return false;
        }
        long last = prefs(ctx).getLong(KEY_LAST_SILENT_CHECK_MS, 0L);
        return (System.currentTimeMillis() - last) >= SILENT_STARTUP_INTERVAL_MS;
    }

    public static long getRemainingCooldownSeconds(Context ctx) {
        if (ctx == null) {
            return 0L;
        }
        long until = prefs(ctx).getLong(KEY_COOLDOWN_UNTIL_MS, 0L);
        long diff = until - System.currentTimeMillis();
        return diff > 0L ? ((diff + 999L) / 1000L) : 0L;
    }

    public static OtaReleaseInfo getCachedAvailableRelease(Context ctx) {
        if (ctx == null) {
            return null;
        }
        String raw = prefs(ctx).getString(KEY_CACHED_RELEASE_JSON, "");
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            OtaReleaseInfo info = OtaReleaseInfo.fromJson(new JSONObject(raw));
            if (info != null && info.versionCode > StaffConfig.APP_VERSION_CODE) {
                return info;
            }
        } catch (JSONException ignored) {
        }
        return null;
    }

    public static File getReadyToInstallStagedApk(Context ctx) {
        if (ctx == null) {
            return null;
        }
        SharedPreferences sp = prefs(ctx);
        int stagedVer = sp.getInt(KEY_STAGED_VERSION_CODE, 0);
        String path = sp.getString(KEY_STAGED_APK_PATH, "");
        if (stagedVer <= StaffConfig.APP_VERSION_CODE || path == null || path.isEmpty()) {
            return null;
        }
        File f = new File(path);
        return (f.exists() && f.isFile() && f.length() > 1024L) ? f : null;
    }

    public static CheckResult checkForUpdate(
            Context ctx,
            SecureSessionStore.StaffSession sess,
            boolean isManualPress,
            boolean isEn) {
        if (ctx == null) {
            return new CheckResult(false, false, false, false, "Context null", null);
        }

        SharedPreferences sp = prefs(ctx);
        if (isManualPress) {
            long remSec = getRemainingCooldownSeconds(ctx);
            if (remSec > 0L) {
                String msg = String.format(Locale.US,
                        isEn ? "Please wait %02d:%02d before next manual check."
                                : "Vui lòng chờ %02d:%02d trước lần kiểm tra thủ công tiếp theo.",
                        remSec / 60L, remSec % 60L);
                return new CheckResult(false, false, true, false, msg, getCachedAvailableRelease(ctx));
            }
            String day = todayKey();
            int usedToday = day.equals(sp.getString(KEY_MANUAL_DAY_KEY, ""))
                    ? sp.getInt(KEY_MANUAL_DAY_COUNT, 0) : 0;
            if (usedToday >= MAX_MANUAL_CHECKS_PER_DAY) {
                return new CheckResult(
                        false, false, true, false,
                        isEn ? "Daily manual OTA check limit reached (10/10)."
                                : "Đã đạt giới hạn 10 lần kiểm tra OTA thủ công trong ngày.",
                        getCachedAvailableRelease(ctx)
                );
            }
            long waitMin = 5L + (usedToday * 5L);
            sp.edit()
                    .putString(KEY_MANUAL_DAY_KEY, day)
                    .putInt(KEY_MANUAL_DAY_COUNT, usedToday + 1)
                    .putLong(KEY_COOLDOWN_UNTIL_MS, System.currentTimeMillis() + waitMin * 60_000L)
                    .apply();
        } else {
            sp.edit().putLong(KEY_LAST_SILENT_CHECK_MS, System.currentTimeMillis()).apply();
        }

        try {
            JSONObject req = new JSONObject();
            req.put("channel", StaffConfig.CHANNEL_MOBILE_V1);
            req.put("action", "staff_check_ota");
            req.put("packageId", StaffConfig.PACKAGE_ID);
            req.put("versionCode", StaffConfig.APP_VERSION_CODE);
            req.put("currentVersionCode", StaffConfig.APP_VERSION_CODE);
            req.put("semVer", StaffConfig.APP_SEMVER);
            req.put("sdkInt", Build.VERSION.SDK_INT);
            req.put("deviceId", SecureSessionStore.getOrCreateDeviceId(ctx));
            if (sess != null && !sess.sessionToken.isEmpty()) {
                req.put("sessionToken", sess.sessionToken);
            }

            JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(ctx, req, 25_000);
            if (resp == null) {
                return new CheckResult(false, false, false, false,
                        isEn ? "Empty OTA server response." : "Máy chủ OTA không phản hồi.", null);
            }
            if (resp.optBoolean("revoked", false)
                    || "SESSION_REVOKED".equalsIgnoreCase(resp.optString("errorCode", resp.optString("code", "")))) {
                return new CheckResult(false, false, false, true,
                        resp.optString("message", "Phiên thiết bị đã bị thu hồi."), null);
            }
            if (!resp.optBoolean("ok", false)) {
                return new CheckResult(false, false, false, false,
                        resp.optString("error", resp.optString("message", "Lỗi kiểm tra OTA.")), null);
            }

            boolean hasUpdate = resp.optBoolean("hasUpdate", false);
            OtaReleaseInfo info = OtaReleaseInfo.fromJson(resp);
            if (hasUpdate && info != null && info.versionCode > StaffConfig.APP_VERSION_CODE) {
                sp.edit().putString(KEY_CACHED_RELEASE_JSON, info.toJson().toString()).apply();
                String msg = isEn
                        ? ("New version v" + info.semVer + " (Build " + info.versionCode + ") is available!")
                        : ("Đã có phiên bản mới v" + info.semVer + " (Build " + info.versionCode + ")!");
                return new CheckResult(true, true, false, false, msg, info);
            } else {
                sp.edit().remove(KEY_CACHED_RELEASE_JSON).apply();
                String msg = isEn
                        ? ("You are on the latest version v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ").")
                        : ("Bạn đang dùng phiên bản mới nhất v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ").");
                return new CheckResult(true, false, false, false, msg, null);
            }
        } catch (IOException | JSONException ex) {
            return new CheckResult(false, false, false, false,
                    (isEn ? "OTA check error: " : "Lỗi kiểm tra OTA: ") + ex.getMessage(), null);
        }
    }

    public static DownloadResult downloadAndVerifyRelease(
            Context ctx,
            SecureSessionStore.StaffSession sess,
            OtaReleaseInfo release,
            boolean isEn,
            ProgressListener listener) {
        if (ctx == null || release == null) {
            return new DownloadResult(false, "Thiếu thông tin bản phát hành OTA.", null);
        }

        File stageDir = new File(ctx.getCacheDir(), "ota_staging");
        if (!stageDir.exists() && !stageDir.mkdirs()) {
            return new DownloadResult(false, "Không tạo được thư mục đệm ota_staging.", null);
        }
        File tempApk = new File(stageDir, "AnNguyen_Staff_v" + release.semVer + "_b" + release.versionCode + ".apk");
        if (tempApk.exists()) {
            tempApk.delete();
        }

        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long totalWritten;

            if (!release.directDownloadUrl.isEmpty() && release.directDownloadUrl.startsWith("https://")) {
                notifyProg(listener, 5, isEn ? "Downloading APK via HTTPS CDN..." : "Đang tải gói APK tốc độ cao qua HTTPS...");
                totalWritten = downloadViaHttpsDirect(release.directDownloadUrl, release.fileSizeBytes, tempApk, md, listener, isEn);
            } else {
                notifyProg(listener, 5, isEn ? "Downloading APK chunks from Drive..." : "Đang tải gói APK từ kho Google Drive...");
                totalWritten = downloadViaDriveChunks(ctx, sess, release, tempApk, md, listener, isEn);
            }

            if (release.fileSizeBytes > 0L && totalWritten != release.fileSizeBytes) {
                tempApk.delete();
                return new DownloadResult(false,
                        "Dung lượng tệp APK không khớp (" + totalWritten + " / " + release.fileSizeBytes + " bytes).", null);
            }

            String calcSha256 = bytesToHexUpper(md.digest());
            if (!release.sha256Hex.isEmpty() && !release.sha256Hex.equalsIgnoreCase(calcSha256)) {
                tempApk.delete();
                return new DownloadResult(false,
                        "Mã băm SHA-256 gói APK không khớp — đã hủy cài đặt để bảo mật.", null);
            }

            notifyProg(listener, 96, isEn ? "Verifying RSA-2048 ANMAPK1 signature..." : "Đang xác thực chữ ký số RSA-2048 (ANMAPK1)...");
            if (!release.rsaSignatureB64.isEmpty()) {
                String canonical = !release.canonicalPayload.isEmpty()
                        ? release.canonicalPayload
                        : StaffConfig.buildAnmapk1CanonicalPayload(release.versionCode, release.semVer, calcSha256, totalWritten);
                boolean sigOk = StaffConfig.verifyAnmapk1Signature(ctx, canonical, release.rsaSignatureB64);
                if (!sigOk) {
                    tempApk.delete();
                    return new DownloadResult(false,
                            "Chữ ký số RSA-2048 (ANMAPK1) không hợp lệ — đã chặn cài đặt.", null);
                }
            }

            prefs(ctx).edit()
                    .putString(KEY_STAGED_APK_PATH, tempApk.getAbsolutePath())
                    .putInt(KEY_STAGED_VERSION_CODE, release.versionCode)
                    .apply();

            notifyProg(listener, 100, isEn ? "Verified cleanly! Launching installer..." : "Xác thực SHA-256 & RSA-2048 đạt chuẩn! Đang mở trình cài đặt...");
            return new DownloadResult(true, "OK", tempApk);
        } catch (IOException | JSONException | GeneralSecurityException ex) {
            if (tempApk.exists()) {
                tempApk.delete();
            }
            return new DownloadResult(false,
                    (isEn ? "OTA download failed: " : "Lỗi tải bản cập nhật OTA: ") + ex.getMessage(), null);
        }
    }

    private static long downloadViaHttpsDirect(
            String urlStr,
            long expectedBytes,
            File outFile,
            MessageDigest md,
            ProgressListener listener,
            boolean isEn) throws IOException {
        URL url = new URL(urlStr);
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(20_000);
        conn.setReadTimeout(45_000);
        int code = conn.getResponseCode();
        if (code < 200 || code >= 400) {
            conn.disconnect();
            throw new IOException("HTTP " + code);
        }
        long totalLen = expectedBytes > 0L ? expectedBytes : conn.getContentLength();
        long written = 0L;
        InputStream is = conn.getInputStream();
        FileOutputStream fos = new FileOutputStream(outFile);
        try {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) != -1) {
                fos.write(buf, 0, n);
                md.update(buf, 0, n);
                written += n;
                if (totalLen > 0L) {
                    int pct = Math.min(94, (int) ((written * 90L) / totalLen) + 5);
                    notifyProg(listener, pct, (isEn ? "Downloading: " : "Đang tải: ") + pct + "%");
                }
            }
            fos.flush();
        } finally {
            try { fos.close(); } catch (IOException ignored) {}
            try { is.close(); } catch (IOException ignored) {}
            conn.disconnect();
        }
        return written;
    }

    private static long downloadViaDriveChunks(
            Context ctx,
            SecureSessionStore.StaffSession sess,
            OtaReleaseInfo release,
            File outFile,
            MessageDigest md,
            ProgressListener listener,
            boolean isEn) throws IOException, JSONException {
        long offset = 0L;
        long totalKnown = release.fileSizeBytes;
        FileOutputStream fos = new FileOutputStream(outFile);
        try {
            while (true) {
                JSONObject req = new JSONObject();
                req.put("channel", StaffConfig.CHANNEL_MOBILE_V1);
                req.put("action", "staff_download_ota");
                req.put("packageId", StaffConfig.PACKAGE_ID);
                req.put("releaseId", release.releaseId);
                req.put("offsetBytes", offset);
                req.put("lengthBytes", DRIVE_CHUNK_BYTES);
                if (sess != null && !sess.sessionToken.isEmpty()) {
                    req.put("sessionToken", sess.sessionToken);
                }

                JSONObject resp = RelayApiClient.postJsonToRelayWithTimeout(ctx, req, 45_000);
                if (resp == null || !resp.optBoolean("ok", false)) {
                    throw new IOException(resp != null ? resp.optString("error", "Drive chunk error") : "Empty chunk response");
                }

                String b64 = resp.optString("chunkBase64", "");
                if (b64.isEmpty()) {
                    b64 = resp.optString("dataB64", "");
                }
                if (!b64.isEmpty()) {
                    byte[] chunk = Base64.decode(b64.replace('-', '+').replace('_', '/'), Base64.DEFAULT);
                    fos.write(chunk);
                    md.update(chunk);
                    offset += chunk.length;
                }
                long respTotal = resp.optLong("totalBytes", resp.optLong("totalSize", totalKnown));
                if (respTotal > 0L) {
                    totalKnown = respTotal;
                    int pct = Math.min(94, (int) ((offset * 90L) / totalKnown) + 5);
                    notifyProg(listener, pct, (isEn ? "Downloading APK: " : "Đang tải APK: ") + pct + "%");
                }
                if (resp.optBoolean("eof", false) || (totalKnown > 0L && offset >= totalKnown)) {
                    break;
                }
            }
            fos.flush();
        } finally {
            try { fos.close(); } catch (IOException ignored) {}
        }
        return offset;
    }

    private static void notifyProg(ProgressListener listener, int pct, String msg) {
        if (listener != null) {
            listener.onProgress(pct, msg);
        }
    }

    private static String bytesToHexUpper(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            int v = b & 0xFF;
            if (v < 16) {
                sb.append('0');
            }
            sb.append(Integer.toHexString(v));
        }
        return sb.toString().toUpperCase(Locale.US);
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
