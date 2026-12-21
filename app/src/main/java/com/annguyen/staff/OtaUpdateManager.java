package com.annguyen.staff;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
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
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;

/**
 * Bo Quan ly Cap nhat OTA Chay Ngam Theo Gio Chan (Giai doan 1 - v1.5.0 Build 7):
 * - Xoa bo hoan toan o Trung tam Cap nhat OTA thu cong va bo dem nguoc 10/10 tren giao dien.
 * - Tu dong kiem tra ngam moi 2 gio 1 lan tinh dung theo moc GIO CHAN dia phuong:
 *   00:00, 02:00, 04:00, 06:00, 08:00, 10:00, 12:00, 14:00, 16:00, 18:00, 20:00, 22:00
 *   ket hop JobScheduler he thong (OtaEvenHourJobService) va bo hen gio phien mo app.
 * - Khi phat hien ban cap nhat moi hop le (khop chu ky RSA-2048 ANMAPK1):
 *   + Neu dang chay ngam: Day Thong bao he thong (Notification) de nguoi dung cham cai dat.
 *   + Neu dang mo ung dung: Hien hop thoai cap nhat gon nhe (Bat buoc hoac Tuy chon).
 * - Giu nguyen 4 chot chan kiem dinh mat ma ANMAPK1 truoc khi goi PackageInstaller.
 */
public final class OtaUpdateManager {

    public static final int JOB_ID_EVEN_HOUR_OTA = 2602;
    public static final String EXTRA_FROM_OTA_NOTIFICATION = "extra_from_ota_notification";

    private static final String OTA_NOTIF_CHANNEL_ID = "annguyen_staff_ota_updates";
    private static final int OTA_NOTIF_ID = 260207;

    private static final String PREF_OTA_STATE = "annguyen_staff_ota_state_v1";
    private static final String KEY_LAST_CHECKED_EVEN_SLOT = "last_checked_even_hour_slot";
    private static final String KEY_LAST_NOTIFIED_VERCODE = "last_notified_ota_vercode";
    private static final String KEY_DISMISSED_OPTIONAL_VERCODE = "dismissed_optional_vercode";
    private static final String KEY_LAST_AUTO_CHECK_MS = "last_auto_check_epoch_ms";
    private static final String KEY_LAST_CHECK_DISPLAY = "last_check_display_hm";
    private static final String KEY_CACHED_RELEASE_JSON = "cached_release_json";
    private static final String KEY_STAGED_APK_FILENAME = "staged_verified_apk_filename";
    private static final String KEY_STAGED_APK_VERCODE = "staged_verified_apk_vercode";
    private static final String KEY_STAGED_APK_SEMVER = "staged_verified_apk_semver";

    private static final int CDN_CONNECT_TIMEOUT_MS = 15000;
    private static final int CDN_READ_TIMEOUT_MS = 45000;
    private static final int MAX_CDN_REDIRECTS = 6;
    private static final long MAX_APK_SIZE_BYTES = 64L * 1024L * 1024L;
    private static final long JOB_DEADLINE_WINDOW_MS = 90L * 1000L;

    private OtaUpdateManager() {}

    public interface DownloadProgressListener {
        void onProgress(long downloadedBytes, long totalBytes, int percent, String stageLabel);
    }

    /**
     * Lop tuong thich cau noi Giai doan 1 -> Giai doan 2 truoc khi xoa han the OTA khoi MainActivity.
     */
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
            long mins = remainingSeconds / 60L;
            long secs = remainingSeconds % 60L;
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

    private static String nowLocalHm() {
        return new SimpleDateFormat("HH:mm dd/MM", Locale.US).format(new Date());
    }

    // =========================================================================
    // 1. Bo Tinh Lich Gio Chan 2 Tieng (00:00, 02:00, 04:00 ... 22:00) & JobScheduler
    // =========================================================================

    /**
     * Tra ve ma khung 2 gio chan hien tai theo gio dia phuong, vi du "2026-12-21_22:00".
     */
    public static String computeEvenHourSlotKeyForEpoch(long epochMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(epochMs);
        int year = cal.get(Calendar.YEAR);
        int month = cal.get(Calendar.MONTH) + 1;
        int day = cal.get(Calendar.DAY_OF_MONTH);
        int evenHour = (cal.get(Calendar.HOUR_OF_DAY) / StaffConfig.OTA_EVEN_HOUR_STEP)
                * StaffConfig.OTA_EVEN_HOUR_STEP;
        return String.format(Locale.US, "%04d-%02d-%02d_%02d:00", year, month, day, evenHour);
    }

    public static String computeCurrentEvenHourSlotKey() {
        return computeEvenHourSlotKeyForEpoch(System.currentTimeMillis());
    }

    /**
     * Tinh chinh xac moc thoi gian (epoch ms) cua GIO CHAN tiep theo:
     * 00:00:00.000, 02:00:00.000, 04:00:00.000, ..., 22:00:00.000, 00:00:00.000 (ngay ke).
     */
    public static long computeNextEvenHourEpochMs(long nowEpochMs) {
        Calendar next = Calendar.getInstance();
        next.setTimeInMillis(nowEpochMs);
        next.set(Calendar.MILLISECOND, 0);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MINUTE, 0);
        int curHour = next.get(Calendar.HOUR_OF_DAY);
        int step = StaffConfig.OTA_EVEN_HOUR_STEP;
        int hoursToAdd = step - (curHour % step);
        next.add(Calendar.HOUR_OF_DAY, hoursToAdd);
        return next.getTimeInMillis();
    }

    public static long computeDelayToNextEvenHourMs() {
        long now = System.currentTimeMillis();
        long nextMs = computeNextEvenHourEpochMs(now);
        return Math.max(5000L, nextMs - now);
    }

    public static String formatNextEvenHourDisplay() {
        long nextMs = computeNextEvenHourEpochMs(System.currentTimeMillis());
        return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(nextMs));
    }

    public static boolean isCurrentEvenHourSlotChecked(Context ctx) {
        if (ctx == null) {
            return false;
        }
        String savedSlot = prefs(ctx).getString(KEY_LAST_CHECKED_EVEN_SLOT, "");
        return computeCurrentEvenHourSlotKey().equals(savedSlot);
    }

    public static void markCurrentEvenHourSlotChecked(Context ctx) {
        if (ctx == null) {
            return;
        }
        prefs(ctx).edit()
                .putString(KEY_LAST_CHECKED_EVEN_SLOT, computeCurrentEvenHourSlotKey())
                .putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis())
                .putString(KEY_LAST_CHECK_DISPLAY, nowLocalHm())
                .apply();
    }

    /**
     * Dat lich JobScheduler he thong chay ngam dung moc gio chan ke tiep (00:00, 02:00, 04:00...).
     */
    public static void scheduleNextEvenHourBackgroundCheck(Context ctx) {
        if (ctx == null) {
            return;
        }
        try {
            JobScheduler scheduler = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (scheduler == null) {
                return;
            }
            long minLatencyMs = computeDelayToNextEvenHourMs();
            ComponentName serviceComp = new ComponentName(ctx, OtaEvenHourJobService.class);
            JobInfo jobInfo = new JobInfo.Builder(JOB_ID_EVEN_HOUR_OTA, serviceComp)
                    .setMinimumLatency(minLatencyMs)
                    .setOverrideDeadline(minLatencyMs + JOB_DEADLINE_WINDOW_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build();
            scheduler.schedule(jobInfo);
        } catch (RuntimeException ignored) {
        }
    }

    public static boolean shouldRunSilentStartupCheck(Context ctx) {
        OtaReleaseInfo cached = getCachedAvailableRelease(ctx);
        if (cached != null && cached.isMandatory) {
            return true;
        }
        return !isCurrentEvenHourSlotChecked(ctx);
    }

    public static boolean isOptionalUpdateDismissedForSession(Context ctx, int versionCode) {
        if (ctx == null || versionCode <= 0) {
            return false;
        }
        return prefs(ctx).getInt(KEY_DISMISSED_OPTIONAL_VERCODE, 0) == versionCode;
    }

    public static void markOptionalUpdateDismissed(Context ctx, int versionCode) {
        if (ctx == null) {
            return;
        }
        prefs(ctx).edit().putInt(KEY_DISMISSED_OPTIONAL_VERCODE, versionCode).apply();
    }

    /**
     * Thuc thi kiem tra OTA ngam tai moc gio chan (tu JobService hoac bo hen gio trong ung dung).
     */
    public static CheckResult runSilentEvenHourCheck(Context ctx, boolean postNotificationIfFound) {
        if (ctx == null) {
            return new CheckResult(false, false, false, false, false, "NO_CONTEXT", "", null);
        }
        scheduleNextEvenHourBackgroundCheck(ctx);
        SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(ctx);
        boolean isEn = StaffConfig.isEnglish(ctx);
        CheckResult res = checkForUpdate(ctx, sess, false, isEn);
        if (res.ok) {
            markCurrentEvenHourSlotChecked(ctx);
        }
        if (postNotificationIfFound && res.updateAvailable && res.releaseInfo != null) {
            postSystemOtaNotificationIfNeeded(ctx, res.releaseInfo, isEn);
        }
        return res;
    }

    public static void postSystemOtaNotificationIfNeeded(Context ctx, OtaReleaseInfo release, boolean isEn) {
        if (ctx == null || release == null || !AppPermissionsHelper.hasNotificationPermission(ctx)) {
            return;
        }
        SharedPreferences sp = prefs(ctx);
        int lastNotified = sp.getInt(KEY_LAST_NOTIFIED_VERCODE, 0);
        if (!release.isMandatory && lastNotified == release.versionCode) {
            return;
        }
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(
                        OTA_NOTIF_CHANNEL_ID,
                        isEn ? "An Nguyen Staff Software Updates" : "Cập nhật Phần mềm An Nguyên Staff",
                        NotificationManager.IMPORTANCE_HIGH
                );
                ch.setDescription(isEn
                        ? "Background even-hour OTA update notifications"
                        : "Thông báo tự động khi có bản cập nhật mới theo khung giờ chẵn");
                nm.createNotificationChannel(ch);
            }

            Intent openIntent = new Intent(ctx, MainActivity.class);
            openIntent.putExtra(EXTRA_FROM_OTA_NOTIFICATION, true);
            openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(
                    ctx,
                    OTA_NOTIF_ID,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            String title = release.isMandatory
                    ? (isEn ? "⚠️ Mandatory Update v" + release.semVer : "⚠️ Bản cập nhật Bắt buộc v" + release.semVer)
                    : (isEn ? "📲 New Update v" + release.semVer + " Ready" : "📲 Đã có bản cập nhật mới v" + release.semVer);
            String body = isEn
                    ? "Tap to verify RSA-2048 signature and install v" + release.semVer + " (" + release.formatFileSize() + ")."
                    : "Chạm để mở ứng dụng, xác thực RSA-2048 và nâng cấp lên v" + release.semVer + " (" + release.formatFileSize() + ").";

            Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? new Notification.Builder(ctx, OTA_NOTIF_CHANNEL_ID)
                    : new Notification.Builder(ctx);

            Notification notif = nb
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();

            nm.notify(OTA_NOTIF_ID, notif);
            sp.edit().putInt(KEY_LAST_NOTIFIED_VERCODE, release.versionCode).apply();
        } catch (RuntimeException ignored) {
        }
    }

    // =========================================================================
    // 2. Co che Kiem tra, Tai & Kiem dinh 4 Chot chan ANMAPK1
    // =========================================================================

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

    public static CooldownStatus getCooldownStatus(Context ctx) {
        long remSec = computeDelayToNextEvenHourMs() / 1000L;
        return new CooldownStatus(true, false, 0, 12, remSec, 120);
    }

    public static String getLastCheckTimeDisplay(Context ctx, boolean isEn) {
        String saved = prefs(ctx).getString(KEY_LAST_CHECK_DISPLAY, "");
        if (saved == null || saved.isEmpty()) {
            return isEn
                    ? ("Next auto-check at " + formatNextEvenHourDisplay())
                    : ("Tự kiểm tra lúc " + formatNextEvenHourDisplay());
        }
        return saved;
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

        scheduleNextEvenHourBackgroundCheck(ctx);
        prefs(ctx).edit()
                .putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis())
                .apply();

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
            markCurrentEvenHourSlotChecked(ctx);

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
                        "",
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
                        isEn ? "Latest version v" + StaffConfig.APP_SEMVER + "."
                                : "Đang ở phiên bản mới nhất v" + StaffConfig.APP_SEMVER + ".",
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
                        isEn ? "Blocked foreign package ID: " + candidate.packageId
                                : "Đã chặn gói APK khác mã định danh: " + candidate.packageId,
                        null
                );
            }

            if (candidate.rsaSignatureB64u.isEmpty()
                    || candidate.sha256HexUpper.length() != 64
                    || candidate.fileSizeBytes <= 0L) {
                return new CheckResult(
                        false,
                        false,
                        false,
                        false,
                        false,
                        "MISSING_CRYPTO_METADATA",
                        isEn ? "Ignored unsigned OTA record." : "Bỏ qua bản ghi OTA chưa ký số ANMAPK1.",
                        null
                );
            }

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
                                    : "Từ chối bản cập nhật: Chữ ký số RSA-2048 (ANMAPK1) không khớp.",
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

            saveCachedRelease(ctx, candidate);
            String msg = isEn
                    ? "New update v" + candidate.semVer + " (Build " + candidate.versionCode + ") is ready."
                    : "Đã có bản cập nhật mới v" + candidate.semVer + " (Build " + candidate.versionCode + ").";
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
                    (isEn ? "Cannot reach OTA Relay: " : "Không kết nối được máy chủ OTA: ") + netEx.getMessage(),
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
                            : "Đang tải gói APK từ kho Google Drive riêng tư An Nguyên...");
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
                return isEn ? "Gate 1 Failed: Invalid Android APK (ZIP PK) header."
                        : "Chốt chặn 1 thất bại: Tệp tải về không đúng định dạng Android APK (PK).";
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
                    ? "Gate 3 Failed: SHA-256 hash mismatch!"
                    : "Chốt chặn 3 thất bại: Mã băm SHA-256 không khớp!";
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
                        ? "Gate 4 Failed: Invalid ANMAPK1 RSA-2048 digital signature!"
                        : "Chốt chặn 4 thất bại: Chữ ký số RSA-2048 (ANMAPK1) không hợp lệ!";
            }
        } catch (GeneralSecurityException secEx) {
            return (isEn ? "Gate 4 RSA Key Error: " : "Chốt chặn 4 — Lỗi khóa RSA-2048: ") + secEx.getMessage();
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
        return "Silent Even-Hour OTA Schedule (" + StaffConfig.OTA_RELEASE_CHANNEL + "): "
                + (isEn ? "Next check at " : "Mốc kiểm tra kế tiếp: ")
                + formatNextEvenHourDisplay();
    }
}
