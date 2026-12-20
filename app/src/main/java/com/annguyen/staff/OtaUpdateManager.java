package com.annguyen.staff;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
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
 * Bo Quan ly Cap nhat OTA Noi bo An Nguyen Staff Mobile (Giai doan 1.3):
 * - Kenh rieng biet: Staff_Apk_Releases (tach khoi App_Releases .exe va APK Car Box).
 * - Gioi han nhan kiem tra thu cong luy tien: 5 + n * 5 phut, toi da 10 lan/ngay kem dem nguoc MM:SS.
 * - Ho tro 2 nguon tai goi .apk:
 *   1) Luong HTTPS truc tiep tu CDN / GitHub Releases (theo doi tien trinh % theo byte).
 *   2) Luong JSON Base64 tu kho Google Drive rieng tu qua Google Apps Script Relay.
 * - Kiem dinh 4 tang truoc khi goi PackageInstaller qua ApkFileProvider:
 *   Magic ZIP PK 0x504B0304 -> Dung luong byte -> Ma bam SHA-256 -> Chu ky RSA-2048 chuan ANMAPK1.
 */
public final class OtaUpdateManager {

    private static final String PREF_OTA_STATE = "annguyen_staff_ota_state_v1";
    private static final String KEY_MANUAL_DAY_YMD = "manual_day_ymd";
    private static final String KEY_MANUAL_COUNT_TODAY = "manual_count_today";
    private static final String KEY_COOLDOWN_UNTIL_MS = "cooldown_until_epoch_ms";
    private static final String KEY_LAST_AUTO_CHECK_MS = "last_auto_check_epoch_ms";
    private static final String KEY_LAST_CHECK_DISPLAY = "last_check_display_hm";
    private static final String KEY_CACHED_RELEASE_JSON = "cached_release_json";
    private static final String KEY_STAGED_APK_FILENAME = "staged_verified_apk_filename";
    private static final String KEY_STAGED_APK_VERCODE = "staged_verified_apk_vercode";
    private static final String KEY_STAGED_APK_SEMVER = "staged_verified_apk_semver";

    private static final long AUTO_CHECK_MIN_INTERVAL_MS = 20L * 60L * 1000L;
    private static final int CDN_CONNECT_TIMEOUT_MS = 15000;
    private static final int CDN_READ_TIMEOUT_MS = 45000;
    private static final int MAX_CDN_REDIRECTS = 6;
    private static final long MAX_APK_SIZE_BYTES = 64L * 1024L * 1024L;

    private OtaUpdateManager() {}

    public interface DownloadProgressListener {
        void onProgress(long downloadedBytes, long totalBytes, int percent, String stageLabel);
    }

    public static final class CooldownStatus {
        public final boolean canManualCheckNow;
        public final boolean dailyLimitReached;
        public final int manualChecksUsedToday;
        public final int maxManualChecksPerDay;
        public final long remainingSeconds;
        public final int nextCooldownMinutes;

        public CooldownStatus(
                boolean canManualCheckNow,
                boolean dailyLimitReached,
                int manualChecksUsedToday,
                int maxManualChecksPerDay,
                long remainingSeconds,
                int nextCooldownMinutes) {
            this.canManualCheckNow = canManualCheckNow;
            this.dailyLimitReached = dailyLimitReached;
            this.manualChecksUsedToday = manualChecksUsedToday;
            this.maxManualChecksPerDay = maxManualChecksPerDay;
            this.remainingSeconds = Math.max(0L, remainingSeconds);
            this.nextCooldownMinutes = nextCooldownMinutes;
        }

        public String formatRemainingMmSs() {
            long totalSec = remainingSeconds;
            long mins = totalSec / 60L;
            long secs = totalSec % 60L;
            return String.format(Locale.US, "%02d:%02d", mins, secs);
        }
    }

    public static final class OtaReleaseInfo {
        public final String releaseId;
        public final String packageId;
        public final int versionCode;
        public final String semVer;
        public final String publishedAt;
        public final boolean isMandatory;
        public final String fileName;
        public final long fileSizeBytes;
        public final String sha256HexUpper;
        public final String rsaSignatureB64u;
        public final String driveFileId;
        public final String externalCdnUrl;
        public final String notesVi;
        public final String notesEn;

        public OtaReleaseInfo(
                String releaseId,
                String packageId,
                int versionCode,
                String semVer,
                String publishedAt,
                boolean isMandatory,
                String fileName,
                long fileSizeBytes,
                String sha256HexUpper,
                String rsaSignatureB64u,
                String driveFileId,
                String externalCdnUrl,
                String notesVi,
                String notesEn) {
            this.releaseId = safe(releaseId);
            this.packageId = safe(packageId).isEmpty() ? StaffConfig.APP_PACKAGE_ID : safe(packageId);
            this.versionCode = versionCode;
            this.semVer = safe(semVer);
            this.publishedAt = safe(publishedAt);
            this.isMandatory = isMandatory;
            this.fileName = sanitizeApkFileName(fileName, this.semVer, versionCode);
            this.fileSizeBytes = Math.max(0L, fileSizeBytes);
            this.sha256HexUpper = safe(sha256HexUpper).toUpperCase(Locale.US);
            this.rsaSignatureB64u = safe(rsaSignatureB64u);
            this.driveFileId = safe(driveFileId);
            this.externalCdnUrl = safe(externalCdnUrl);
            this.notesVi = safe(notesVi);
            this.notesEn = safe(notesEn);
        }

        public String getLocalizedNotes(boolean isEn) {
            if (isEn) {
                if (!notesEn.isEmpty()) {
                    return notesEn;
                }
                if (!notesVi.isEmpty()) {
                    return notesVi;
                }
                return "• Security & performance update for An Nguyen Staff Mobile.";
            }
            if (!notesVi.isEmpty()) {
                return notesVi;
            }
            if (!notesEn.isEmpty()) {
                return notesEn;
            }
            return "• Bản nâng cấp tính năng và tối ưu bảo mật cho ứng dụng Nhân viên An Nguyên.";
        }

        public String formatFileSize() {
            if (fileSizeBytes <= 0L) {
                return "APK";
            }
            if (fileSizeBytes < 1024L * 1024L) {
                long kb = Math.max(1L, Math.round(fileSizeBytes / 1024.0));
                return kb + " KB";
            }
            double mb = fileSizeBytes / (1024.0 * 1024.0);
            return String.format(Locale.US, "%.2f MB", mb);
        }

        public String getCanonicalSigningString() {
            return StaffConfig.buildCanonicalOtaSigningPayload(
                    versionCode, semVer, sha256HexUpper, fileSizeBytes
            );
        }

        public JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("releaseId", releaseId);
            o.put("packageId", packageId);
            o.put("versionCode", versionCode);
            o.put("semVer", semVer);
            o.put("publishedAt", publishedAt);
            o.put("isMandatory", isMandatory);
            o.put("fileName", fileName);
            o.put("fileSizeBytes", fileSizeBytes);
            o.put("sha256HexUpper", sha256HexUpper);
            o.put("rsaSignatureB64u", rsaSignatureB64u);
            o.put("driveFileId", driveFileId);
            o.put("externalCdnUrl", externalCdnUrl);
            o.put("notesVi", notesVi);
            o.put("notesEn", notesEn);
            return o;
        }

        public static OtaReleaseInfo fromJson(JSONObject src) {
            if (src == null) {
                return null;
            }
            int vCode = src.optInt("versionCode", 0);
            String sVer = src.optString("semVer", src.optString("version", "")).trim();
            if (vCode <= 0 && !sVer.isEmpty()) {
                vCode = deriveFallbackVersionCodeFromSemVer(sVer);
            }
            boolean mandatory = src.optBoolean("isMandatory", false)
                    || src.optBoolean("mandatory", false)
                    || "TRUE".equalsIgnoreCase(src.optString("isMandatory", ""))
                    || "1".equals(src.optString("isMandatory", ""));

            long fSize = src.optLong("fileSizeBytes", src.optLong("fileSize", 0L));
            String sha = src.optString("sha256HexUpper",
                    src.optString("sha256Hex", src.optString("sha256", ""))).trim();
            String sig = src.optString("rsaSignatureB64u",
                    src.optString("rsaSigB64u", src.optString("signature", ""))).trim();
            String cdn = src.optString("externalCdnUrl",
                    src.optString("downloadUrl", src.optString("cdnUrl", ""))).trim();

            return new OtaReleaseInfo(
                    src.optString("releaseId", ""),
                    src.optString("packageId", StaffConfig.APP_PACKAGE_ID),
                    vCode,
                    sVer,
                    src.optString("publishedAt", src.optString("releaseDate", "")),
                    mandatory,
                    src.optString("fileName", ""),
                    fSize,
                    sha,
                    sig,
                    src.optString("driveFileId", ""),
                    cdn,
                    src.optString("notesVi", src.optString("releaseNotesVi", "")),
                    src.optString("notesEn", src.optString("releaseNotesEn", ""))
            );
        }
    }

    public static final class CheckResult {
        public final boolean ok;
        public final boolean updateAvailable;
        public final boolean sessionRevoked;
        public final boolean cooldownBlocked;
        public final boolean serverStage4Pending;
        public final String statusCode;
        public final String message;
        public final OtaReleaseInfo releaseInfo;

        public CheckResult(
                boolean ok,
                boolean updateAvailable,
                boolean sessionRevoked,
                boolean cooldownBlocked,
                boolean serverStage4Pending,
                String statusCode,
                String message,
                OtaReleaseInfo releaseInfo) {
            this.ok = ok;
            this.updateAvailable = updateAvailable;
            this.sessionRevoked = sessionRevoked;
            this.cooldownBlocked = cooldownBlocked;
            this.serverStage4Pending = serverStage4Pending;
            this.statusCode = safe(statusCode);
            this.message = safe(message);
            this.releaseInfo = releaseInfo;
        }
    }

    public static final class DownloadResult {
        public final boolean ok;
        public final boolean sessionRevoked;
        public final String errorCode;
        public final String message;
        public final File verifiedApkFile;

        public DownloadResult(
                boolean ok,
                boolean sessionRevoked,
                String errorCode,
                String message,
                File verifiedApkFile) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.errorCode = safe(errorCode);
            this.message = safe(message);
            this.verifiedApkFile = verifiedApkFile;
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_OTA_STATE, Context.MODE_PRIVATE);
    }

    private static String todayLocalYmd() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    private static String nowLocalHm() {
        return new SimpleDateFormat("HH:mm dd/MM", Locale.US).format(new Date());
    }

    private static String sanitizeApkFileName(String rawName, String semVer, int versionCode) {
        String cleanVer = (semVer == null || semVer.trim().isEmpty())
                ? ("b" + versionCode)
                : semVer.trim().replaceAll("[^A-Za-z0-9._-]", "_");
        if (rawName != null && !rawName.trim().isEmpty()) {
            String candidate = rawName.trim().replaceAll("[^A-Za-z0-9._-]", "_");
            if (candidate.toLowerCase(Locale.US).endsWith(".apk") && !candidate.contains("..")) {
                return candidate;
            }
        }
        return "AnNguyen_Staff_v" + cleanVer + "_b" + versionCode + ".apk";
    }

    private static int deriveFallbackVersionCodeFromSemVer(String semVer) {
        String[] parts = semVer.split("\\.");
        try {
            int major = parts.length > 0 ? Integer.parseInt(parts[0].replaceAll("[^0-9]", "")) : 1;
            int minor = parts.length > 1 ? Integer.parseInt(parts[1].replaceAll("[^0-9]", "")) : 0;
            int patch = parts.length > 2 ? Integer.parseInt(parts[2].replaceAll("[^0-9]", "")) : 0;
            if (major == 1 && minor == 0 && patch == 0) {
                return 1;
            }
            return major * 100 + minor * 10 + patch;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static synchronized CooldownStatus getCooldownStatus(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        String today = todayLocalYmd();
        String savedDay = sp.getString(KEY_MANUAL_DAY_YMD, "");
        int usedToday = sp.getInt(KEY_MANUAL_COUNT_TODAY, 0);
        long cooldownUntil = sp.getLong(KEY_COOLDOWN_UNTIL_MS, 0L);

        if (!today.equals(savedDay)) {
            usedToday = 0;
            cooldownUntil = 0L;
            sp.edit()
                    .putString(KEY_MANUAL_DAY_YMD, today)
                    .putInt(KEY_MANUAL_COUNT_TODAY, 0)
                    .putLong(KEY_COOLDOWN_UNTIL_MS, 0L)
                    .apply();
        }

        int maxPerDay = StaffConfig.OTA_MAX_MANUAL_CHECKS_PER_DAY;
        int nextMinutes = StaffConfig.OTA_BASE_COOLDOWN_MINUTES
                + (usedToday * StaffConfig.OTA_STEP_COOLDOWN_MINUTES);

        if (usedToday >= maxPerDay) {
            return new CooldownStatus(false, true, usedToday, maxPerDay, 0L, nextMinutes);
        }

        long now = System.currentTimeMillis();
        if (cooldownUntil > now) {
            long remSec = (cooldownUntil - now + 999L) / 1000L;
            return new CooldownStatus(false, false, usedToday, maxPerDay, remSec, nextMinutes);
        }

        return new CooldownStatus(true, false, usedToday, maxPerDay, 0L, nextMinutes);
    }

    private static synchronized void recordManualCheckConsumed(Context ctx) {
        CooldownStatus current = getCooldownStatus(ctx);
        int n = current.manualChecksUsedToday;
        int waitMinutes = StaffConfig.OTA_BASE_COOLDOWN_MINUTES
                + (n * StaffConfig.OTA_STEP_COOLDOWN_MINUTES);
        long untilMs = System.currentTimeMillis() + (waitMinutes * 60L * 1000L);

        prefs(ctx).edit()
                .putString(KEY_MANUAL_DAY_YMD, todayLocalYmd())
                .putInt(KEY_MANUAL_COUNT_TODAY, n + 1)
                .putLong(KEY_COOLDOWN_UNTIL_MS, untilMs)
                .putString(KEY_LAST_CHECK_DISPLAY, nowLocalHm())
                .apply();
    }

    public static String getLastCheckTimeDisplay(Context ctx, boolean isEn) {
        String saved = prefs(ctx).getString(KEY_LAST_CHECK_DISPLAY, "");
        if (saved == null || saved.isEmpty()) {
            return isEn ? "Not checked yet" : "Chưa kiểm tra phiên này";
        }
        return saved;
    }

    public static boolean shouldRunSilentStartupCheck(Context ctx) {
        OtaReleaseInfo cached = getCachedAvailableRelease(ctx);
        if (cached != null && cached.isMandatory) {
            return true;
        }
        long lastAuto = prefs(ctx).getLong(KEY_LAST_AUTO_CHECK_MS, 0L);
        return (System.currentTimeMillis() - lastAuto) >= AUTO_CHECK_MIN_INTERVAL_MS;
    }

    public static OtaReleaseInfo getCachedAvailableRelease(Context ctx) {
        String raw = prefs(ctx).getString(KEY_CACHED_RELEASE_JSON, "");
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        try {
            OtaReleaseInfo info = OtaReleaseInfo.fromJson(new JSONObject(raw));
            if (info != null && info.versionCode > StaffConfig.APP_VERSION_CODE) {
                return info;
            }
            prefs(ctx).edit().remove(KEY_CACHED_RELEASE_JSON).apply();
            return null;
        } catch (JSONException e) {
            return null;
        }
    }

    private static void saveCachedRelease(Context ctx, OtaReleaseInfo info) {
        if (info == null || info.versionCode <= StaffConfig.APP_VERSION_CODE) {
            prefs(ctx).edit().remove(KEY_CACHED_RELEASE_JSON).apply();
            return;
        }
        try {
            prefs(ctx).edit().putString(KEY_CACHED_RELEASE_JSON, info.toJson().toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    public static CheckResult checkForUpdate(
            Context ctx,
            SecureSessionStore.StaffSession session,
            boolean isManualPress,
            boolean isEn) {

        if (isManualPress) {
            CooldownStatus cd = getCooldownStatus(ctx);
            if (cd.dailyLimitReached) {
                return new CheckResult(
                        false,
                        false,
                        false,
                        true,
                        false,
                        "DAILY_LIMIT_REACHED",
                        isEn ? "Daily manual OTA check limit reached (10/10). Automatic checks remain active."
                                : "Đã đạt giới hạn 10/10 lần bấm kiểm tra OTA thủ công trong ngày. Chế độ kiểm tra tự động vẫn hoạt động.",
                        getCachedAvailableRelease(ctx)
                );
            }
            if (!cd.canManualCheckNow) {
                return new CheckResult(
                        false,
                        false,
                        false,
                        true,
                        false,
                        "COOLDOWN_ACTIVE",
                        (isEn ? "Progressive server-protection cooldown active. Please wait "
                                : "Đang trong chu kỳ chờ bảo vệ hạn mức máy chủ. Vui lòng đợi ")
                                + cd.formatRemainingMmSs(),
                        getCachedAvailableRelease(ctx)
                );
            }
            recordManualCheckConsumed(ctx);
        } else {
            prefs(ctx).edit()
                    .putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis())
                    .apply();
        }

        try {
            JSONObject req = new JSONObject();
            req.put("action", "check_staff_apk_ota");
            req.put("channel", StaffConfig.OTA_RELEASE_CHANNEL);
            req.put("relayToken", StaffConfig.getActiveRelayToken(ctx));
            req.put("packageId", StaffConfig.APP_PACKAGE_ID);
            req.put("currentVersionCode", StaffConfig.APP_VERSION_CODE);
            req.put("currentSemVer", StaffConfig.APP_SEMVER);
            req.put("deviceId", SecureSessionStore.getOrCreateDeviceInstallId(ctx));
            if (session != null) {
                req.put("staffId", session.staffId);
                req.put("account", session.account);
                req.put("role", session.role);
                req.put("activeEntity", session.activeEntity);
                if (!session.offlineDemoMode) {
                    req.put("sessionToken", session.sessionToken);
                }
            }

            JSONObject resp = RelayApiClient.postJsonToRelay(ctx, req);
            prefs(ctx).edit().putString(KEY_LAST_CHECK_DISPLAY, nowLocalHm()).apply();

            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String errMsg = resp.optString("error", resp.optString("message", "")).trim();

            if (resp.optBoolean("revoked", false)
                    || "SESSION_REVOKED".equalsIgnoreCase(code)
                    || "ACCOUNT_LOCKED".equalsIgnoreCase(code)) {
                return new CheckResult(
                        false,
                        false,
                        true,
                        false,
                        false,
                        "SESSION_REVOKED",
                        errMsg.isEmpty()
                                ? (isEn ? "Session revoked remotely by Administrator."
                                : "Phiên làm việc trên điện thoại đã bị Quản trị viên thu hồi.")
                                : errMsg,
                        null
                );
            }

            boolean stage4NotDeployedYet = errMsg.contains("Missing Windows ID")
                    || errMsg.toLowerCase(Locale.US).contains("unknown action")
                    || errMsg.toLowerCase(Locale.US).contains("unsupported action")
                    || "UNSUPPORTED_ACTION".equalsIgnoreCase(code);

            if (!resp.optBoolean("ok", false) && stage4NotDeployedYet) {
                return new CheckResult(
                        true,
                        false,
                        false,
                        false,
                        true,
                        "STAGE4_CHANNEL_PENDING",
                        isEn ? "Running latest v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + "). Relay reachable; Staff_Apk_Releases table activates in Stage 4."
                                : "Đang ở bản mới nhất v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + "). Kết nối Relay thông suốt (bảng Staff_Apk_Releases sẽ kích hoạt ở Giai đoạn 4).",
                        null
                );
            }

            if (!resp.optBoolean("ok", false)) {
                return new CheckResult(
                        false,
                        false,
                        false,
                        false,
                        false,
                        code.isEmpty() ? "OTA_CHECK_FAILED" : code,
                        errMsg.isEmpty()
                                ? (isEn ? "OTA server returned an error." : "Máy chủ OTA trả về thông báo lỗi.")
                                : errMsg,
                        getCachedAvailableRelease(ctx)
                );
            }

            JSONObject relObj = resp.optJSONObject("release");
            OtaReleaseInfo candidate = OtaReleaseInfo.fromJson(relObj != null ? relObj : resp);
            boolean hasFlag = resp.optBoolean("hasUpdate",
                    resp.optBoolean("updateAvailable", candidate != null && candidate.versionCode > StaffConfig.APP_VERSION_CODE));

            if (!hasFlag || candidate == null || candidate.versionCode <= StaffConfig.APP_VERSION_CODE) {
                saveCachedRelease(ctx, null);
                return new CheckResult(
                        true,
                        false,
                        false,
                        false,
                        false,
                        "UP_TO_DATE",
                        isEn ? "You are on the latest published version v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ")."
                                : "Điện thoại đang chạy phiên bản mới nhất v" + StaffConfig.APP_SEMVER + " (Build " + StaffConfig.APP_VERSION_CODE + ").",
                        null
                );
            }

            if (!StaffConfig.APP_PACKAGE_ID.equals(candidate.packageId)) {
                return new CheckResult(
                        false,
                        false,
                        false,
                        false,
                        false,
                        "PACKAGE_ID_MISMATCH",
                        isEn ? "Blocked foreign package ID on OTA channel: " + candidate.packageId
                                : "Đã chặn gói APK khác mã định danh trên kênh OTA: " + candidate.packageId,
                        null
                );
            }

            if (!candidate.rsaSignatureB64u.isEmpty()
                    && !candidate.sha256HexUpper.isEmpty()
                    && candidate.fileSizeBytes > 0L) {
                try {
                    boolean sigValid = StaffConfig.verifyOtaPackageSignature(
                            ctx,
                            candidate.versionCode,
                            candidate.semVer,
                            candidate.sha256HexUpper,
                            candidate.fileSizeBytes,
                            candidate.rsaSignatureB64u
                    );
                    if (!sigValid) {
                        return new CheckResult(
                                false,
                                false,
                                false,
                                false,
                                false,
                                "MANIFEST_RSA_INVALID",
                                isEn ? "Rejected OTA manifest: RSA-2048 (ANMAPK1) signature mismatch."
                                        : "Từ chối bản cập nhật: Chữ ký số RSA-2048 (ANMAPK1) trên thông tin phát hành không hợp lệ.",
                                null
                        );
                    }
                } catch (GeneralSecurityException secEx) {
                    return new CheckResult(
                            false,
                            false,
                            false,
                            false,
                            false,
                            "RSA_KEY_ERROR",
                            (isEn ? "RSA-2048 verification error: " : "Lỗi khóa công khai RSA-2048: ") + secEx.getMessage(),
                            null
                    );
                }
            }

            saveCachedRelease(ctx, candidate);
            String msg = isEn
                    ? "New update v" + candidate.semVer + " (Build " + candidate.versionCode + ") is ready to download."
                    : "Đã có bản cập nhật mới v" + candidate.semVer + " (Build " + candidate.versionCode + ") sẵn sàng tải về.";
            return new CheckResult(
                    true,
                    true,
                    false,
                    false,
                    false,
                    "UPDATE_AVAILABLE",
                    msg,
                    candidate
            );

        } catch (IOException | JSONException netEx) {
            return new CheckResult(
                    false,
                    false,
                    false,
                    false,
                    false,
                    "NETWORK_ERROR",
                    (isEn ? "Cannot check OTA server: " : "Không thể kết nối máy chủ OTA: ") + netEx.getMessage(),
                    getCachedAvailableRelease(ctx)
            );
        }
    }

    public static DownloadResult downloadAndVerifyRelease(
            Context ctx,
            OtaReleaseInfo release,
            SecureSessionStore.StaffSession session,
            boolean isEn,
            DownloadProgressListener listener) {

        if (release == null || release.versionCode <= StaffConfig.APP_VERSION_CODE) {
            return new DownloadResult(
                    false,
                    false,
                    "INVALID_RELEASE",
                    isEn ? "No newer OTA release selected." : "Không có gói cập nhật mới hơn để tải.",
                    null
            );
        }
        if (release.sha256HexUpper.length() != 64 || release.rsaSignatureB64u.isEmpty()) {
            return new DownloadResult(
                    false,
                    false,
                    "MISSING_CRYPTO_METADATA",
                    isEn ? "OTA package is missing SHA-256 or ANMAPK1 RSA-2048 signature."
                            : "Gói phát hành OTA thiếu mã băm SHA-256 hoặc chữ ký số RSA-2048 (ANMAPK1).",
                    null
            );
        }

        File stagingDir = ApkFileProvider.getOtaStagingDir(ctx);
        ApkFileProvider.cleanOldStagedApks(ctx, release.fileName);

        File finalApk = new File(stagingDir, release.fileName);
        if (finalApk.isFile() && verifyExistingFileCryptographically(ctx, finalApk, release)) {
            rememberVerifiedStagedApk(ctx, finalApk.getName(), release.versionCode, release.semVer);
            if (listener != null) {
                listener.onProgress(finalApk.length(), finalApk.length(), 100,
                        isEn ? "Verified cached APK (ANMAPK1 OK)" : "Gói APK đã tải sẵn & khớp chữ ký ANMAPK1");
            }
            return new DownloadResult(
                    true,
                    false,
                    "OK_CACHED",
                    isEn ? "Verified SHA-256 & RSA-2048 signature." : "Đã xác thực khớp SHA-256 và chữ ký RSA-2048.",
                    finalApk
            );
        }

        File tempPart = new File(stagingDir, release.fileName + ".part");
        if (tempPart.exists()) {
            //noinspection ResultOfMethodCallIgnored
            tempPart.delete();
        }

        boolean downloaded = false;
        String lastTransportError = "";

        if (release.externalCdnUrl.startsWith("https://")) {
            try {
                downloadViaHttpsCdn(release.externalCdnUrl, tempPart, release.fileSizeBytes, isEn, listener);
                downloaded = true;
            } catch (IOException cdnErr) {
                lastTransportError = cdnErr.getMessage();
                if (tempPart.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tempPart.delete();
                }
            }
        }

        if (!downloaded) {
            try {
                DownloadResult relayErr = downloadViaDriveRelayBase64(ctx, release, session, tempPart, isEn, listener);
                if (relayErr != null) {
                    if (tempPart.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        tempPart.delete();
                    }
                    return relayErr;
                }
                downloaded = true;
            } catch (IOException | JSONException ex) {
                if (tempPart.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tempPart.delete();
                }
                String detail = lastTransportError.isEmpty()
                        ? ex.getMessage()
                        : ("CDN: " + lastTransportError + " | Drive Relay: " + ex.getMessage());
                return new DownloadResult(
                        false,
                        false,
                        "DOWNLOAD_FAILED",
                        (isEn ? "OTA download failed: " : "Lỗi tải gói cập nhật OTA: ") + detail,
                        null
                );
            }
        }

        if (listener != null) {
            listener.onProgress(tempPart.length(), tempPart.length(), 96,
                    isEn ? "Verifying SHA-256 & RSA-2048 (ANMAPK1)..."
                            : "Đang kiểm định SHA-256 & chữ ký số RSA-2048 (ANMAPK1)...");
        }

        String gateFailure = runFourGateApkAudit(ctx, tempPart, release, isEn);
        if (gateFailure != null) {
            //noinspection ResultOfMethodCallIgnored
            tempPart.delete();
            return new DownloadResult(
                    false,
                    false,
                    "SECURITY_VERIFICATION_FAILED",
                    gateFailure,
                    null
            );
        }

        if (finalApk.exists()) {
            //noinspection ResultOfMethodCallIgnored
            finalApk.delete();
        }
        if (!tempPart.renameTo(finalApk)) {
            try {
                copyFileBytes(tempPart, finalApk);
                //noinspection ResultOfMethodCallIgnored
                tempPart.delete();
            } catch (IOException copyEx) {
                return new DownloadResult(
                        false,
                        false,
                        "STAGING_WRITE_ERROR",
                        (isEn ? "Cannot finalize staged APK: " : "Lỗi lưu tệp APK vào vùng đệm OTA: ") + copyEx.getMessage(),
                        null
                );
            }
        }

        rememberVerifiedStagedApk(ctx, finalApk.getName(), release.versionCode, release.semVer);
        if (listener != null) {
            listener.onProgress(finalApk.length(), finalApk.length(), 100,
                    isEn ? "SHA-256 & RSA-2048 Verified — Ready to install!"
                            : "Đã xác thực SHA-256 & RSA-2048 — Sẵn sàng cài đặt!");
        }

        return new DownloadResult(
                true,
                false,
                "OK",
                isEn ? "Package verified cleanly (ANMAPK1 RSA-2048)."
                        : "Gói APK hợp lệ (khớp SHA-256 & chữ ký số ANMAPK1).",
                finalApk
        );
    }

    private static void downloadViaHttpsCdn(
            String httpsUrl,
            File destFile,
            long expectedBytes,
            boolean isEn,
            DownloadProgressListener listener) throws IOException {

        String currentUrl = httpsUrl;
        for (int hop = 0; hop <= MAX_CDN_REDIRECTS; hop++) {
            URL url = new URL(currentUrl);
            if (!"https".equalsIgnoreCase(url.getProtocol())) {
                throw new IOException("Blocked non-HTTPS OTA redirect: " + url.getProtocol());
            }
            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CDN_CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(CDN_READ_TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream, */*");
            conn.setRequestProperty("User-Agent", "AnNguyenStaffMobile/" + StaffConfig.APP_SEMVER);

            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307
                    || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) {
                    throw new IOException("CDN redirect missing Location header.");
                }
                currentUrl = new URL(url, loc.trim()).toString();
                continue;
            }

            if (code < 200 || code >= 300) {
                conn.disconnect();
                throw new IOException("CDN HTTP " + code);
            }

            long contentLen = conn.getContentLengthLong();
            long total = contentLen > 0L ? contentLen : expectedBytes;

            try (InputStream is = conn.getInputStream();
                 FileOutputStream fos = new FileOutputStream(destFile)) {
                byte[] buf = new byte[8192];
                long downloaded = 0L;
                int lastPct = -1;
                int n;
                while ((n = is.read(buf)) != -1) {
                    downloaded += n;
                    if (downloaded > MAX_APK_SIZE_BYTES) {
                        throw new IOException("APK exceeded 64 MB safety cap.");
                    }
                    fos.write(buf, 0, n);
                    if (listener != null) {
                        int pct = total > 0L ? (int) Math.min(95L, (downloaded * 95L) / total) : 50;
                        if (pct != lastPct) {
                            lastPct = pct;
                            listener.onProgress(downloaded, total, pct,
                                    isEn ? "Downloading via HTTPS CDN..." : "Đang tải gói APK qua CDN HTTPS...");
                        }
                    }
                }
                fos.flush();
            } finally {
                conn.disconnect();
            }
            return;
        }
        throw new IOException("Too many CDN redirects.");
    }

    private static DownloadResult downloadViaDriveRelayBase64(
            Context ctx,
            OtaReleaseInfo release,
            SecureSessionStore.StaffSession session,
            File destFile,
            boolean isEn,
            DownloadProgressListener listener) throws IOException, JSONException {

        if (listener != null) {
            listener.onProgress(0L, release.fileSizeBytes, 15,
                    isEn ? "Requesting encrypted APK from An Nguyen Private Drive..."
                            : "Đang yêu cầu gói APK từ kho Google Drive riêng tư An Nguyên...");
        }

        JSONObject req = new JSONObject();
        req.put("action", "download_staff_apk_ota");
        req.put("channel", StaffConfig.OTA_RELEASE_CHANNEL);
        req.put("relayToken", StaffConfig.getActiveRelayToken(ctx));
        req.put("packageId", StaffConfig.APP_PACKAGE_ID);
        req.put("releaseId", release.releaseId);
        req.put("versionCode", release.versionCode);
        req.put("semVer", release.semVer);
        req.put("driveFileId", release.driveFileId);
        req.put("deviceId", SecureSessionStore.getOrCreateDeviceInstallId(ctx));
        if (session != null) {
            req.put("staffId", session.staffId);
            req.put("account", session.account);
            if (!session.offlineDemoMode) {
                req.put("sessionToken", session.sessionToken);
            }
        }

        JSONObject resp = RelayApiClient.postJsonToRelay(ctx, req);
        String code = resp.optString("code", resp.optString("errorCode", "")).trim();
        if (resp.optBoolean("revoked", false)
                || "SESSION_REVOKED".equalsIgnoreCase(code)
                || "ACCOUNT_LOCKED".equalsIgnoreCase(code)) {
            return new DownloadResult(
                    false,
                    true,
                    "SESSION_REVOKED",
                    resp.optString("message", isEn ? "Session revoked by Admin." : "Phiên làm việc đã bị thu hồi."),
                    null
            );
        }

        if (!resp.optBoolean("ok", false)) {
            String err = resp.optString("error", resp.optString("message", "Drive Relay error"));
            throw new IOException(err);
        }

        String b64 = resp.optString("fileBase64", resp.optString("dataBase64", "")).trim();
        if (b64.isEmpty()) {
            throw new IOException(isEn ? "Empty fileBase64 payload from Drive Relay."
                    : "Máy chủ Drive Relay không trả về dữ liệu fileBase64.");
        }

        if (listener != null) {
            listener.onProgress(release.fileSizeBytes / 2L, release.fileSizeBytes, 70,
                    isEn ? "Decoding Base64 APK package..." : "Đang giải mã gói cài đặt Base64...");
        }

        byte[] apkBytes;
        try {
            apkBytes = StaffConfig.decodeFlexibleBase64(b64.replaceAll("\\s+", ""));
        } catch (IllegalArgumentException b64Ex) {
            throw new IOException("Invalid Base64 APK stream: " + b64Ex.getMessage());
        }

        if (apkBytes.length > MAX_APK_SIZE_BYTES) {
            throw new IOException("Decoded APK exceeded 64 MB limit.");
        }

        try (FileOutputStream fos = new FileOutputStream(destFile)) {
            fos.write(apkBytes);
            fos.flush();
        }

        if (listener != null) {
            listener.onProgress(apkBytes.length, apkBytes.length, 92,
                    isEn ? "Saved to secure OTA cache." : "Đã ghi vào bộ đệm OTA an toàn.");
        }
        return null;
    }

    private static String runFourGateApkAudit(
            Context ctx,
            File apkFile,
            OtaReleaseInfo release,
            boolean isEn) {

        if (apkFile == null || !apkFile.isFile() || apkFile.length() < 64L) {
            return isEn ? "Gate 1 Failed: Downloaded file is empty or truncated."
                    : "Chốt chặn 1 thất bại: Tệp tải về bị rỗng hoặc đứt quãng.";
        }

        byte[] head = new byte[4];
        try (FileInputStream fis = new FileInputStream(apkFile)) {
            if (fis.read(head) != 4
                    || head[0] != 0x50 || head[1] != 0x4B || head[2] != 0x03 || head[3] != 0x04) {
                return isEn ? "Gate 1 Failed: File does not have a valid Android APK (ZIP PK) header."
                        : "Chốt chặn 1 thất bại: Tệp tải về không đúng định dạng nhị phân Android APK (PK).";
            }
        } catch (IOException e) {
            return (isEn ? "Gate 1 I/O Error: " : "Lỗi đọc tệp kiểm định: ") + e.getMessage();
        }

        long actualSize = apkFile.length();
        if (release.fileSizeBytes > 0L && actualSize != release.fileSizeBytes) {
            return isEn
                    ? ("Gate 2 Failed: File size mismatch (Expected " + release.fileSizeBytes + " B, got " + actualSize + " B).")
                    : ("Chốt chặn 2 thất bại: Sai lệch dung lượng tệp (Kỳ vọng " + release.fileSizeBytes + " byte, thực nhận " + actualSize + " byte).");
        }

        String actualSha256;
        try {
            actualSha256 = computeFileSha256Upper(apkFile);
        } catch (IOException | NoSuchAlgorithmException e) {
            return (isEn ? "Gate 3 Hash Error: " : "Lỗi tính mã băm SHA-256: ") + e.getMessage();
        }

        if (!actualSha256.equalsIgnoreCase(release.sha256HexUpper)) {
            return isEn
                    ? ("Gate 3 Failed: SHA-256 hash mismatch! File was altered in transit.")
                    : ("Chốt chặn 3 thất bại: Mã băm SHA-256 không khớp! Gói tải về đã bị biến đổi trên đường truyền.");
        }

        try {
            boolean sigOk = StaffConfig.verifyOtaPackageSignature(
                    ctx,
                    release.versionCode,
                    release.semVer,
                    actualSha256,
                    actualSize,
                    release.rsaSignatureB64u
            );
            if (!sigOk) {
                return isEn
                        ? "Gate 4 Failed: Invalid ANMAPK1 RSA-2048 digital signature! Installation aborted."
                        : "Chốt chặn 4 thất bại: Chữ ký số RSA-2048 (ANMAPK1) không hợp lệ! Đã hủy cài đặt để bảo vệ điện thoại.";
            }
        } catch (GeneralSecurityException secEx) {
            return (isEn ? "Gate 4 RSA Key Error: " : "Chốt chặn 4 — Lỗi xác thực khóa RSA-2048: ") + secEx.getMessage();
        }

        return null;
    }

    private static boolean verifyExistingFileCryptographically(
            Context ctx,
            File apkFile,
            OtaReleaseInfo release) {
        return runFourGateApkAudit(ctx, apkFile, release, false) == null;
    }

    public static String computeFileSha256Upper(File f) throws IOException, NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(Locale.US, "%02X", b & 0xFF));
        }
        return sb.toString();
    }

    private static void copyFileBytes(File src, File dst) throws IOException {
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                fos.write(buf, 0, n);
            }
            fos.flush();
        }
    }

    public static boolean canInstallPackagesNow(Context ctx) {
        return ctx.getPackageManager().canRequestPackageInstalls();
    }

    public static void openUnknownSourcesSettings(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        try {
            Intent intent = new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())
            );
            activity.startActivity(intent);
        } catch (ActivityNotFoundException fallbackEx) {
            Intent generic = new Intent(Settings.ACTION_SECURITY_SETTINGS);
            activity.startActivity(generic);
        }
    }

    private static void rememberVerifiedStagedApk(Context ctx, String fileName, int versionCode, String semVer) {
        prefs(ctx).edit()
                .putString(KEY_STAGED_APK_FILENAME, fileName)
                .putInt(KEY_STAGED_APK_VERCODE, versionCode)
                .putString(KEY_STAGED_APK_SEMVER, semVer == null ? "" : semVer)
                .apply();
    }

    public static File getReadyToInstallStagedApk(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        int stagedCode = sp.getInt(KEY_STAGED_APK_VERCODE, 0);
        String name = sp.getString(KEY_STAGED_APK_FILENAME, "");
        if (stagedCode <= StaffConfig.APP_VERSION_CODE || name == null || name.isEmpty()) {
            if (stagedCode > 0 && stagedCode <= StaffConfig.APP_VERSION_CODE) {
                clearStagedApkRecord(ctx);
            }
            return null;
        }
        File f = new File(ApkFileProvider.getOtaStagingDir(ctx), name);
        if (!f.isFile() || f.length() < 64L) {
            clearStagedApkRecord(ctx);
            return null;
        }
        return f;
    }

    public static String getReadyStagedSemVer(Context ctx) {
        return prefs(ctx).getString(KEY_STAGED_APK_SEMVER, "");
    }

    public static void clearStagedApkRecord(Context ctx) {
        prefs(ctx).edit()
                .remove(KEY_STAGED_APK_FILENAME)
                .remove(KEY_STAGED_APK_VERCODE)
                .remove(KEY_STAGED_APK_SEMVER)
                .apply();
        ApkFileProvider.cleanOldStagedApks(ctx, null);
    }

    public static boolean triggerInstallOrRequestPermission(Activity activity, File verifiedApkFile) throws IOException {
        if (activity == null || activity.isFinishing() || verifiedApkFile == null || !verifiedApkFile.isFile()) {
            throw new IOException("Verified APK file not found in OTA cache.");
        }
        if (!canInstallPackagesNow(activity)) {
            openUnknownSourcesSettings(activity);
            return false;
        }
        Intent installIntent = ApkFileProvider.buildInstallApkIntent(activity, verifiedApkFile);
        activity.startActivity(installIntent);
        return true;
    }

    public static String buildDiagnosticSummary(Context ctx, boolean isEn) {
        boolean rsaReady;
        String rsaStatus;
        try {
            StaffConfig.parseRsaPublicKey(StaffConfig.getConfiguredRsaPublicKeyRaw(ctx));
            rsaReady = true;
            rsaStatus = isEn ? "READY (2048-bit RSA Public Key valid)" : "HỢP LỆ (Đã nạp khóa công khai RSA-2048)";
        } catch (GeneralSecurityException e) {
            rsaReady = false;
            rsaStatus = (isEn ? "ERROR: " : "LỖI: ") + e.getMessage();
        }

        boolean installPerm = canInstallPackagesNow(ctx);
        CooldownStatus cd = getCooldownStatus(ctx);
        String sampleCanonical = StaffConfig.buildCanonicalOtaSigningPayload(
                StaffConfig.APP_VERSION_CODE + 1,
                "1.1.0",
                "E3B0C44298FC1C149AFBF4C8996FB92427AE41E4649B934CA495991B7852B855",
                215040L
        );

        if (isEn) {
            return "OTA CHANNEL DIAGNOSTICS (" + StaffConfig.OTA_RELEASE_CHANNEL + ")\n"
                    + "• Package ID: " + StaffConfig.APP_PACKAGE_ID + "\n"
                    + "• Installed Version: v" + StaffConfig.APP_SEMVER + " (versionCode " + StaffConfig.APP_VERSION_CODE + ")\n"
                    + "• Relay Endpoint: " + (StaffConfig.isUsingCustomRelayEndpoint(ctx) ? "Custom HTTPS" : "Embedded XOR An Nguyen WebScript") + "\n"
                    + "• RSA-2048 Verifier: " + (rsaReady ? "✓ " : "✗ ") + rsaStatus + "\n"
                    + "• Install Permission: " + (installPerm ? "✓ Allowed" : "⚠ Needs 1-time toggle in Settings") + "\n"
                    + "• Manual Check Quota Today: " + cd.manualChecksUsedToday + "/" + cd.maxManualChecksPerDay
                    + " (Next cooldown: " + cd.nextCooldownMinutes + " min)\n\n"
                    + "Canonical Signing Format:\n" + sampleCanonical;
        }
        return "CHẨN ĐOÁN KÊNH CẬP NHẬT OTA (" + StaffConfig.OTA_RELEASE_CHANNEL + ")\n"
                + "• Mã gói ứng dụng: " + StaffConfig.APP_PACKAGE_ID + "\n"
                + "• Phiên bản hiện tại: v" + StaffConfig.APP_SEMVER + " (versionCode " + StaffConfig.APP_VERSION_CODE + ")\n"
                + "• Máy chủ Relay: " + (StaffConfig.isUsingCustomRelayEndpoint(ctx) ? "URL HTTPS tùy chỉnh" : "Cổng WebScript An Nguyên nhúng XOR") + "\n"
                + "• Khóa xác thực RSA-2048: " + (rsaReady ? "✓ " : "✗ ") + rsaStatus + "\n"
                + "• Quyền cài đặt gói nội bộ: " + (installPerm ? "✓ Đã cấp phép" : "⚠ Cần gạt bật 1 lần khi cài bản mới") + "\n"
                + "• Lượt bấm kiểm tra hôm nay: " + cd.manualChecksUsedToday + "/" + cd.maxManualChecksPerDay
                + " (Chu kỳ chờ kế tiếp: " + cd.nextCooldownMinutes + " phút)\n\n"
                + "Cấu trúc chuỗi ký chuẩn ANMAPK1:\n" + sampleCanonical;
    }
}
