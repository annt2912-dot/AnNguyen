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
 * Bo Quan ly Cap nhat Phien ban An Nguon v2.0.0 (Build 10 - Dong bo WebScript v9.6):
 * - An kin toan bo thong tin May chu, Duong dan ket noi, DriveFileId va Link nguon tai.
 * - Tu dong chay ngam kiem tra phien ban moi MOI 4 TIENG (00:00, 04:00, 08:00, 12:00, 16:00, 20:00).
 * - Ho tro duy nhat 01 nut bam thu cong "Kiem tra cap nhat" (runManualButtonCheck).
 * - Ho tro tai nguyen goi (<= 10 MB) va tai ghep tung manh (<= 4 MB/manh khi > 10 MB).
 * - Kiem dinh du 4 chot chan mat ma (ZIP PK + Exact Bytes + SHA-256 + RSA-2048 ANMAPK1).
 */
public final class OtaUpdateManager {

    private static final int LEGACY_JOB_ID_2H = 2602;
    public static final int JOB_ID_FOUR_HOUR_OTA = 2604;
    public static final int JOB_ID_EVEN_HOUR_OTA = JOB_ID_FOUR_HOUR_OTA;
    public static final String EXTRA_FROM_OTA_NOTIFICATION = "extra_from_ota_notification";

    private static final String UPDATE_NOTIF_CHANNEL_ID = "annguyen_staff_app_updates_v2";
    private static final int UPDATE_NOTIF_ID = 260410;

    private static final String PREF_UPDATE_STATE = "annguyen_staff_ota_state_v1";
    private static final String KEY_LAST_CHECKED_4H_SLOT = "last_checked_4h_slot_v96";
    private static final String KEY_LAST_NOTIFIED_VERCODE = "last_notified_ota_vercode";
    private static final String KEY_DISMISSED_OPTIONAL_VERCODE = "dismissed_optional_vercode";
    private static final String KEY_LAST_AUTO_CHECK_MS = "last_auto_check_epoch_ms";
    private static final String KEY_LAST_MANUAL_PRESS_MS = "last_manual_press_epoch_ms";
    private static final String KEY_LAST_CHECK_DISPLAY = "last_check_display_hm";
    private static final String KEY_CACHED_RELEASE_JSON = "cached_release_json_v96";
    private static final String LEGACY_KEY_CACHED_RELEASE_JSON = "cached_release_json";
    private static final String KEY_STAGED_APK_FILENAME = "staged_verified_apk_filename";
    private static final String KEY_STAGED_APK_VERCODE = "staged_verified_apk_vercode";
    private static final String KEY_STAGED_APK_SEMVER = "staged_verified_apk_semver";

    private static final int STREAM_CONNECT_TIMEOUT_MS = 15000;
    private static final int STREAM_READ_TIMEOUT_MS = 45000;
    private static final int MAX_STREAM_REDIRECTS = 6;
    private static final long MAX_APK_SIZE_BYTES = 64L * 1024L * 1024L;
    private static final long JOB_DEADLINE_WINDOW_MS = 120L * 1000L;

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

        public CooldownStatus(boolean canNow, boolean dailyReached, int used, int maxDay, long remSec, int nextMin) {
            this.canManualCheckNow = canNow;
            this.dailyLimitReached = dailyReached;
            this.manualChecksUsedToday = used;
            this.maxManualChecksPerDay = maxDay;
            this.remainingSeconds = Math.max(0L, remSec);
            this.nextCooldownMinutes = nextMin;
        }

        public String formatRemainingMmSs() {
            return String.format(Locale.US, "%02d:%02d", remainingSeconds / 60L, remainingSeconds % 60L);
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
        public final String notesVi;
        public final String notesEn;

        private final transient String transientLegacyRef;
        private final transient String transientLegacyStream;

        public OtaReleaseInfo(String releaseId, String packageId, int versionCode, String semVer,
                              String publishedAt, boolean isMandatory, String fileName, long fileSizeBytes,
                              String sha256HexUpper, String rsaSignatureB64u,
                              String legacyRef, String legacyStream, String notesVi, String notesEn) {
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
            this.transientLegacyRef = safe(legacyRef);
            this.transientLegacyStream = safe(legacyStream);
            this.notesVi = safe(notesVi).isEmpty() ? "" : StaffConfig.scrubEndpointAndOtaSecrets(safe(notesVi), false);
            this.notesEn = safe(notesEn).isEmpty() ? "" : StaffConfig.scrubEndpointAndOtaSecrets(safe(notesEn), true);
        }

        public String getLocalizedNotes(boolean isEn) {
            if (isEn) {
                if (!notesEn.isEmpty()) return notesEn;
                if (!notesVi.isEmpty()) return notesVi;
                return "• Security & performance update for An Nguyen Staff.";
            }
            if (!notesVi.isEmpty()) return notesVi;
            if (!notesEn.isEmpty()) return notesEn;
            return "• Bản nâng cấp tính năng và tối ưu hiệu năng ứng dụng An Nguyên Staff.";
        }

        public String formatFileSize() {
            if (fileSizeBytes <= 0L) return "APK";
            if (fileSizeBytes < 1024L * 1024L) return Math.max(1L, Math.round(fileSizeBytes / 1024.0)) + " KB";
            return String.format(Locale.US, "%.2f MB", fileSizeBytes / (1024.0 * 1024.0));
        }

        public String getCanonicalSigningString() {
            return StaffConfig.buildCanonicalOtaSigningPayload(versionCode, semVer, sha256HexUpper, fileSizeBytes);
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
            o.put("notesVi", notesVi);
            o.put("notesEn", notesEn);
            return o;
        }

        public static OtaReleaseInfo fromJson(JSONObject src) {
            if (src == null) return null;
            int vCode = src.optInt("versionCode", 0);
            String sVer = src.optString("semVer", src.optString("version", "")).trim();
            if (vCode <= 0 && !sVer.isEmpty()) vCode = deriveFallbackVersionCodeFromSemVer(sVer);
            boolean mandatory = src.optBoolean("isMandatory", false) || src.optBoolean("mandatory", false)
                    || "TRUE".equalsIgnoreCase(src.optString("isMandatory", ""))
                    || "1".equals(src.optString("isMandatory", ""));
            long fSize = src.optLong("fileSizeBytes", src.optLong("fileSize", 0L));
            String sha = src.optString("sha256HexUpper", src.optString("sha256Hex", src.optString("sha256", ""))).trim();
            String sig = src.optString("rsaSignatureB64u", src.optString("rsaSigB64u", src.optString("signature", ""))).trim();
            return new OtaReleaseInfo(
                    src.optString("releaseId", ""), src.optString("packageId", StaffConfig.APP_PACKAGE_ID),
                    vCode, sVer, src.optString("publishedAt", src.optString("releaseDate", "")),
                    mandatory, src.optString("fileName", ""), fSize, sha, sig,
                    src.optString("driveFileId", ""), src.optString("externalCdnUrl", src.optString("downloadUrl", "")),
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

        public CheckResult(boolean ok, boolean updateAvailable, boolean sessionRevoked,
                           boolean cooldownBlocked, boolean serverStage4Pending,
                           String statusCode, String message, OtaReleaseInfo releaseInfo) {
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

        public DownloadResult(boolean ok, boolean sessionRevoked, String errorCode, String message, File verifiedApkFile) {
            this.ok = ok;
            this.sessionRevoked = sessionRevoked;
            this.errorCode = safe(errorCode);
            this.message = safe(message);
            this.verifiedApkFile = verifiedApkFile;
        }
    }

    private static String safe(String s) { return s == null ? "" : s.trim(); }

    private static SharedPreferences prefs(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF_UPDATE_STATE, Context.MODE_PRIVATE);
        if (sp.contains(LEGACY_KEY_CACHED_RELEASE_JSON)) sp.edit().remove(LEGACY_KEY_CACHED_RELEASE_JSON).apply();
        return sp;
    }

    private static String nowLocalHm() { return new SimpleDateFormat("HH:mm dd/MM", Locale.US).format(new Date()); }

    // 1. Lich chay ngam moi 4 tieng (00:00, 04:00, 08:00, 12:00, 16:00, 20:00) + Alias tuong thich nguoc
    public static String computeFourHourSlotKeyForEpoch(long epochMs) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(epochMs);
        int step = Math.max(1, StaffConfig.OTA_CHECK_INTERVAL_HOURS);
        int slotHour = (cal.get(Calendar.HOUR_OF_DAY) / step) * step;
        return String.format(Locale.US, "%04d-%02d-%02d_%02d:00",
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH), slotHour);
    }

    public static String computeCurrentFourHourSlotKey() { return computeFourHourSlotKeyForEpoch(System.currentTimeMillis()); }

    public static long computeNextFourHourEpochMs(long nowEpochMs) {
        Calendar next = Calendar.getInstance();
        next.setTimeInMillis(nowEpochMs);
        next.set(Calendar.MILLISECOND, 0);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MINUTE, 0);
        int step = Math.max(1, StaffConfig.OTA_CHECK_INTERVAL_HOURS);
        next.add(Calendar.HOUR_OF_DAY, step - (next.get(Calendar.HOUR_OF_DAY) % step));
        return next.getTimeInMillis();
    }

    public static long computeDelayToNextFourHourMs() {
        long now = System.currentTimeMillis();
        return Math.max(5000L, computeNextFourHourEpochMs(now) - now);
    }

    public static String formatNextFourHourDisplay() {
        return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(computeNextFourHourEpochMs(System.currentTimeMillis())));
    }

    public static boolean isCurrentFourHourSlotChecked(Context ctx) {
        return ctx != null && computeCurrentFourHourSlotKey().equals(prefs(ctx).getString(KEY_LAST_CHECKED_4H_SLOT, ""));
    }

    public static void markCurrentFourHourSlotChecked(Context ctx) {
        if (ctx == null) return;
        prefs(ctx).edit()
                .putString(KEY_LAST_CHECKED_4H_SLOT, computeCurrentFourHourSlotKey())
                .putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis())
                .putString(KEY_LAST_CHECK_DISPLAY, nowLocalHm())
                .apply();
    }

    public static void scheduleNextFourHourBackgroundCheck(Context ctx) {
        if (ctx == null) return;
        StaffConfig.purgeLegacyCustomOverrides(ctx);
        try {
            JobScheduler scheduler = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (scheduler == null) return;
            scheduler.cancel(LEGACY_JOB_ID_2H);
            long minLatencyMs = computeDelayToNextFourHourMs();
            JobInfo jobInfo = new JobInfo.Builder(JOB_ID_FOUR_HOUR_OTA, new ComponentName(ctx, OtaEvenHourJobService.class))
                    .setMinimumLatency(minLatencyMs)
                    .setOverrideDeadline(minLatencyMs + JOB_DEADLINE_WINDOW_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build();
            scheduler.schedule(jobInfo);
        } catch (RuntimeException ignored) {}
    }

    public static String computeEvenHourSlotKeyForEpoch(long epochMs) { return computeFourHourSlotKeyForEpoch(epochMs); }
    public static String computeCurrentEvenHourSlotKey() { return computeCurrentFourHourSlotKey(); }
    public static long computeNextEvenHourEpochMs(long nowEpochMs) { return computeNextFourHourEpochMs(nowEpochMs); }
    public static long computeDelayToNextEvenHourMs() { return computeDelayToNextFourHourMs(); }
    public static String formatNextEvenHourDisplay() { return formatNextFourHourDisplay(); }
    public static boolean isCurrentEvenHourSlotChecked(Context ctx) { return isCurrentFourHourSlotChecked(ctx); }
    public static void markCurrentEvenHourSlotChecked(Context ctx) { markCurrentFourHourSlotChecked(ctx); }
    public static void scheduleNextEvenHourBackgroundCheck(Context ctx) { scheduleNextFourHourBackgroundCheck(ctx); }

    public static boolean shouldRunSilentStartupCheck(Context ctx) {
        OtaReleaseInfo cached = getCachedAvailableRelease(ctx);
        if (cached != null && cached.isMandatory) return true;
        if (ctx == null) return false;
        long lastMs = prefs(ctx).getLong(KEY_LAST_AUTO_CHECK_MS, 0L);
        return lastMs <= 0L || (System.currentTimeMillis() - lastMs) >= StaffConfig.OTA_CHECK_INTERVAL_MS || !isCurrentFourHourSlotChecked(ctx);
    }

    public static boolean isOptionalUpdateDismissedForSession(Context ctx, int versionCode) {
        return ctx != null && versionCode > 0 && prefs(ctx).getInt(KEY_DISMISSED_OPTIONAL_VERCODE, 0) == versionCode;
    }

    public static void markOptionalUpdateDismissed(Context ctx, int versionCode) {
        if (ctx != null) prefs(ctx).edit().putInt(KEY_DISMISSED_OPTIONAL_VERCODE, versionCode).apply();
    }

    public static void clearOptionalUpdateDismissal(Context ctx) {
        if (ctx != null) prefs(ctx).edit().remove(KEY_DISMISSED_OPTIONAL_VERCODE).apply();
    }

    public static CheckResult runSilentFourHourCheck(Context ctx, boolean postNotificationIfFound) {
        if (ctx == null) return new CheckResult(false, false, false, false, false, "NO_CONTEXT", "", null);
        scheduleNextFourHourBackgroundCheck(ctx);
        boolean isEn = StaffConfig.isEnglish(ctx);
        CheckResult res = checkForUpdate(ctx, SecureSessionStore.loadSession(ctx), false, isEn);
        if (res.ok) markCurrentFourHourSlotChecked(ctx);
        if (postNotificationIfFound && res.updateAvailable && res.releaseInfo != null) {
            postSystemOtaNotificationIfNeeded(ctx, res.releaseInfo, isEn);
        }
        return res;
    }

    public static CheckResult runSilentEvenHourCheck(Context ctx, boolean postNotificationIfFound) {
        return runSilentFourHourCheck(ctx, postNotificationIfFound);
    }

    public static CheckResult runManualButtonCheck(Context ctx, SecureSessionStore.StaffSession session, boolean isEn) {
        if (ctx == null) return new CheckResult(false, false, false, false, false, "NO_CONTEXT", "", null);
        clearOptionalUpdateDismissal(ctx);
        SharedPreferences sp = prefs(ctx);
        long now = System.currentTimeMillis();
        long lastPress = sp.getLong(KEY_LAST_MANUAL_PRESS_MS, 0L);
        if (lastPress > 0L && (now - lastPress) < StaffConfig.MANUAL_UPDATE_DEBOUNCE_MS) {
            OtaReleaseInfo cached = getCachedAvailableRelease(ctx);
            if (cached != null) {
                return new CheckResult(true, true, false, false, false, "UPDATE_AVAILABLE",
                        isEn ? ("New version v" + cached.semVer + " is ready to install.")
                                : ("Đã có phiên bản mới v" + cached.semVer + " sẵn sàng nâng cấp."), cached);
            }
            return new CheckResult(true, false, false, false, false, "UP_TO_DATE",
                    isEn ? ("You are on the latest version v" + StaffConfig.APP_SEMVER + ".")
                            : ("Ứng dụng đang ở phiên bản mới nhất v" + StaffConfig.APP_SEMVER + "."), null);
        }
        sp.edit().putLong(KEY_LAST_MANUAL_PRESS_MS, now).apply();
        return checkForUpdate(ctx, session, true, isEn);
    }

    public static void postSystemOtaNotificationIfNeeded(Context ctx, OtaReleaseInfo release, boolean isEn) {
        if (ctx == null || release == null || !AppPermissionsHelper.hasNotificationPermission(ctx)) return;
        SharedPreferences sp = prefs(ctx);
        if (!release.isMandatory && sp.getInt(KEY_LAST_NOTIFIED_VERCODE, 0) == release.versionCode) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(UPDATE_NOTIF_CHANNEL_ID,
                        isEn ? "An Nguyen Staff Version Updates" : "Cập nhật Phiên bản An Nguyên Staff",
                        NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription(isEn ? "Automatic 4-hour software update checks"
                        : "Thông báo tự động khi có phiên bản mới (chu kỳ 4 tiếng)");
                nm.createNotificationChannel(ch);
            }
            Intent openIntent = new Intent(ctx, MainActivity.class);
            openIntent.putExtra(EXTRA_FROM_OTA_NOTIFICATION, true);
            openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(ctx, UPDATE_NOTIF_ID, openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            String title = release.isMandatory
                    ? (isEn ? "⚠️ Required Update v" + release.semVer : "⚠️ Bản cập nhật Bắt buộc v" + release.semVer)
                    : (isEn ? "📲 New Version v" + release.semVer + " Available" : "📲 Đã có phiên bản mới v" + release.semVer);
            String body = isEn
                    ? ("Tap to open An Nguyen Staff and install v" + release.semVer + " (" + release.formatFileSize() + ").")
                    : ("Chạm để mở ứng dụng và nâng cấp lên bản v" + release.semVer + " (" + release.formatFileSize() + ").");

            Notification.Builder nb = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    ? new Notification.Builder(ctx, UPDATE_NOTIF_CHANNEL_ID) : new Notification.Builder(ctx);
            nm.notify(UPDATE_NOTIF_ID, nb.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(title).setContentText(body).setAutoCancel(true).setContentIntent(pi).build());
            sp.edit().putInt(KEY_LAST_NOTIFIED_VERCODE, release.versionCode).apply();
        } catch (RuntimeException ignored) {}
    }

    // 2. Kiem tra Phien ban, Tai Ghep Manh An Nguon (>10MB/4MB) & 4 Chot ANMAPK1
    private static String sanitizeApkFileName(String rawName, String semVer, int versionCode) {
        String cleanVer = (semVer == null || semVer.trim().isEmpty())
                ? ("b" + versionCode) : semVer.trim().replaceAll("[^A-Za-z0-9._-]", "_");
        if (rawName != null && !rawName.trim().isEmpty()) {
            String candidate = rawName.trim().replaceAll("[^A-Za-z0-9._-]", "_");
            if (candidate.toLowerCase(Locale.US).endsWith(".apk") && !candidate.contains("..")) return candidate;
        }
        return "AnNguyen_Staff_v" + cleanVer + "_b" + versionCode + ".apk";
    }

    private static int deriveFallbackVersionCodeFromSemVer(String semVer) {
        String[] parts = semVer.split("\\.");
        try {
            int major = parts.length > 0 ? Integer.parseInt(parts[0].replaceAll("[^0-9]", "")) : 1;
            int minor = parts.length > 1 ? Integer.parseInt(parts[1].replaceAll("[^0-9]", "")) : 0;
            int patch = parts.length > 2 ? Integer.parseInt(parts[2].replaceAll("[^0-9]", "")) : 0;
            return (major == 1 && minor == 0 && patch == 0) ? 1 : (major * 100 + minor * 10 + patch);
        } catch (NumberFormatException e) { return 0; }
    }

    public static CooldownStatus getCooldownStatus(Context ctx) {
        return new CooldownStatus(true, false, 0, StaffConfig.OTA_MAX_MANUAL_CHECKS_PER_DAY,
                computeDelayToNextFourHourMs() / 1000L, 240);
    }

    public static String getLastCheckTimeDisplay(Context ctx, boolean isEn) {
        String saved = prefs(ctx).getString(KEY_LAST_CHECK_DISPLAY, "");
        if (saved == null || saved.isEmpty()) {
            return isEn ? ("Auto-checks every 4h (next: " + formatNextFourHourDisplay() + ")")
                    : ("Tự kiểm tra mỗi 4 tiếng (mốc kế: " + formatNextFourHourDisplay() + ")");
        }
        return saved;
    }

    public static OtaReleaseInfo getCachedAvailableRelease(Context ctx) {
        if (ctx == null) return null;
        String raw = prefs(ctx).getString(KEY_CACHED_RELEASE_JSON, "");
        if (raw == null || raw.isEmpty()) return null;
        try {
            OtaReleaseInfo info = OtaReleaseInfo.fromJson(new JSONObject(raw));
            if (info != null && info.versionCode > StaffConfig.APP_VERSION_CODE) return info;
            prefs(ctx).edit().remove(KEY_CACHED_RELEASE_JSON).apply();
            return null;
        } catch (JSONException e) { return null; }
    }

    private static void saveCachedRelease(Context ctx, OtaReleaseInfo info) {
        if (ctx == null) return;
        if (info == null || info.versionCode <= StaffConfig.APP_VERSION_CODE) {
            prefs(ctx).edit().remove(KEY_CACHED_RELEASE_JSON).apply();
            return;
        }
        try { prefs(ctx).edit().putString(KEY_CACHED_RELEASE_JSON, info.toJson().toString()).apply(); }
        catch (JSONException ignored) {}
    }

    private static boolean isUnknownActionResponse(String code, String errMsg) {
        String c = safe(code).toUpperCase(Locale.US);
        String low = safe(errMsg).toLowerCase(Locale.US);
        return "UNKNOWN_ACTION".equals(c) || "UNSUPPORTED_ACTION".equals(c)
                || "UNKNOWN_APK96_ACTION".equals(c) || low.contains("unknown action")
                || low.contains("unsupported") || errMsg.contains("Missing Windows ID");
    }

    private static void attachCommonRequestFields(Context ctx, JSONObject req,
                                                  SecureSessionStore.StaffSession session) throws JSONException {
        req.put("relayToken", StaffConfig.getActiveRelayToken(ctx));
        req.put("packageId", StaffConfig.APP_PACKAGE_ID);
        req.put("currentVersionCode", StaffConfig.APP_VERSION_CODE);
        req.put("versionCode", StaffConfig.APP_VERSION_CODE);
        req.put("currentSemVer", StaffConfig.APP_SEMVER);
        req.put("appVersion", StaffConfig.APP_SEMVER);
        req.put("deviceId", SecureSessionStore.getOrCreateDeviceInstallId(ctx));
        if (session != null) {
            req.put("staffId", session.staffId);
            req.put("account", session.account);
            req.put("role", session.role);
            req.put("activeEntity", session.activeEntity);
            if (!session.offlineDemoMode) req.put("sessionToken", session.sessionToken);
        }
    }

    public static CheckResult checkForUpdate(Context ctx, SecureSessionStore.StaffSession session,
                                             boolean isManualPress, boolean isEn) {
        scheduleNextFourHourBackgroundCheck(ctx);
        prefs(ctx).edit().putLong(KEY_LAST_AUTO_CHECK_MS, System.currentTimeMillis()).apply();
        try {
            JSONObject req = new JSONObject();
            req.put("action", "apk96_check_ota_v96");
            attachCommonRequestFields(ctx, req, session);

            JSONObject resp = RelayApiClient.postJsonToRelay(ctx, req);
            String code = resp.optString("code", resp.optString("errorCode", "")).trim();
            String errMsg = resp.optString("error", resp.optString("message", "")).trim();

            if (!resp.optBoolean("ok", false) && isUnknownActionResponse(code, errMsg)) {
                JSONObject legacyReq = new JSONObject();
                legacyReq.put("action", "check_staff_apk_ota");
                legacyReq.put("channel", StaffConfig.OTA_RELEASE_CHANNEL);
                attachCommonRequestFields(ctx, legacyReq, session);
                resp = RelayApiClient.postJsonToRelay(ctx, legacyReq);
                code = resp.optString("code", resp.optString("errorCode", "")).trim();
                errMsg = resp.optString("error", resp.optString("message", "")).trim();
            }
            markCurrentFourHourSlotChecked(ctx);

            if (resp.optBoolean("revoked", false) || "SESSION_REVOKED".equalsIgnoreCase(code)
                    || "ACCOUNT_LOCKED".equalsIgnoreCase(code) || "STAFF_OFFBOARDED".equalsIgnoreCase(code)) {
                String revMsg = errMsg.isEmpty()
                        ? (isEn ? "Your mobile session was revoked by Administrator."
                        : "Phiên làm việc trên thiết bị này đã bị Quản trị viên thu hồi.")
                        : StaffConfig.scrubEndpointAndOtaSecrets(errMsg, isEn);
                return new CheckResult(false, false, true, false, false, "SESSION_REVOKED", revMsg, null);
            }
            if (!resp.optBoolean("ok", false) && isUnknownActionResponse(code, errMsg)) {
                return new CheckResult(true, false, false, false, true, "UP_TO_DATE",
                        isEn ? ("You are on the latest version v" + StaffConfig.APP_SEMVER + ".")
                                : ("Ứng dụng đang ở phiên bản mới nhất v" + StaffConfig.APP_SEMVER + "."), null);
            }
            if (!resp.optBoolean("ok", false)) {
                String cleanErr = StaffConfig.scrubEndpointAndOtaSecrets(errMsg.isEmpty()
                        ? (isEn ? "Unable to check version right now." : "Chưa kiểm tra được phiên bản lúc này.")
                        : errMsg, isEn);
                return new CheckResult(false, false, false, false, false,
                        code.isEmpty() ? "UPDATE_CHECK_FAILED" : code, cleanErr, getCachedAvailableRelease(ctx));
            }

            JSONObject relObj = resp.optJSONObject("release");
            OtaReleaseInfo candidate = OtaReleaseInfo.fromJson(relObj != null ? relObj : resp);
            boolean hasFlag = resp.optBoolean("hasUpdate", resp.optBoolean("updateAvailable",
                    candidate != null && candidate.versionCode > StaffConfig.APP_VERSION_CODE));

            if (!hasFlag || candidate == null || candidate.versionCode <= StaffConfig.APP_VERSION_CODE) {
                saveCachedRelease(ctx, null);
                return new CheckResult(true, false, false, false, false, "UP_TO_DATE",
                        isEn ? ("You are on the latest version v" + StaffConfig.APP_SEMVER + ".")
                                : ("Ứng dụng đang ở phiên bản mới nhất v" + StaffConfig.APP_SEMVER + "."), null);
            }
            if (!StaffConfig.APP_PACKAGE_ID.equals(candidate.packageId)) {
                return new CheckResult(false, false, false, false, false, "PACKAGE_ID_MISMATCH",
                        isEn ? "Blocked mismatched package identifier." : "Đã chặn gói cài đặt khác định danh.", null);
            }
            if (candidate.rsaSignatureB64u.isEmpty() || candidate.sha256HexUpper.length() != 64 || candidate.fileSizeBytes <= 0L) {
                return new CheckResult(false, false, false, false, false, "MISSING_CRYPTO_METADATA",
                        isEn ? "Ignored unsigned software package." : "Bỏ qua gói cập nhật chưa ký xác thực bảo mật.", null);
            }
            try {
                if (!StaffConfig.verifyOtaPackageSignature(ctx, candidate.versionCode, candidate.semVer,
                        candidate.sha256HexUpper, candidate.fileSizeBytes, candidate.rsaSignatureB64u)) {
                    return new CheckResult(false, false, false, false, false, "SIGNATURE_INVALID",
                            isEn ? "Rejected update: digital signature mismatch."
                                    : "Từ chối gói cập nhật: chữ ký số bảo mật không khớp.", null);
                }
            } catch (GeneralSecurityException secEx) {
                return new CheckResult(false, false, false, false, false, "RSA_KEY_ERROR",
                        isEn ? "Security key verification error." : "Lỗi kiểm tra khóa chữ ký bảo mật.", null);
            }

            saveCachedRelease(ctx, candidate);
            String msg = isEn
                    ? ("New version v" + candidate.semVer + " (Build " + candidate.versionCode + ") is ready.")
                    : ("Đã có phiên bản mới v" + candidate.semVer + " (Build " + candidate.versionCode + ").");
            return new CheckResult(true, true, false, false, false, "UPDATE_AVAILABLE", msg, candidate);
        } catch (IOException | JSONException netEx) {
            return new CheckResult(false, false, false, false, false, "NETWORK_ERROR",
                    StaffConfig.scrubEndpointAndOtaSecrets(netEx.getMessage(), isEn), getCachedAvailableRelease(ctx));
        }
    }

    public static DownloadResult downloadAndVerifyRelease(Context ctx, OtaReleaseInfo release,
                                                          SecureSessionStore.StaffSession session,
                                                          boolean isEn, DownloadProgressListener listener) {
        if (release == null || release.versionCode <= StaffConfig.APP_VERSION_CODE) {
            return new DownloadResult(false, false, "INVALID_RELEASE",
                    isEn ? "No newer software version available." : "Không có phiên bản mới hơn để tải.", null);
        }
        if (release.sha256HexUpper.length() != 64 || release.rsaSignatureB64u.isEmpty()) {
            return new DownloadResult(false, false, "MISSING_CRYPTO_METADATA",
                    isEn ? "Missing cryptographic verification data." : "Thiếu dữ liệu kiểm định mật mã.", null);
        }

        File stagingDir = ApkFileProvider.getOtaStagingDir(ctx);
        ApkFileProvider.cleanOldStagedApks(ctx, release.fileName);

        File finalApk = new File(stagingDir, release.fileName);
        if (finalApk.isFile() && verifyExistingFileCryptographically(ctx, finalApk, release)) {
            rememberVerifiedStagedApk(ctx, finalApk.getName(), release.versionCode, release.semVer);
            if (listener != null) {
                listener.onProgress(finalApk.length(), finalApk.length(), 100,
                        isEn ? "Verified ready-to-install package" : "Gói cập nhật đã xác thực sẵn sàng cài đặt");
            }
            return new DownloadResult(true, false, "OK_CACHED",
                    isEn ? "Package verified and ready." : "Gói cập nhật hợp lệ, sẵn sàng cài đặt.", finalApk);
        }

        File tempPart = new File(stagingDir, release.fileName + ".part");
        if (tempPart.exists()) tempPart.delete();

        try {
            DownloadResult stealthErr = downloadStealthChunkedOrLegacy(ctx, release, session, tempPart, isEn, listener);
            if (stealthErr != null) {
                if (tempPart.exists()) tempPart.delete();
                return stealthErr;
            }
        } catch (IOException | JSONException ex) {
            if (tempPart.exists()) tempPart.delete();
            return new DownloadResult(false, false, "DOWNLOAD_FAILED",
                    (isEn ? "Update download interrupted: " : "Tải bản cập nhật gián đoạn: ")
                            + StaffConfig.scrubEndpointAndOtaSecrets(ex.getMessage(), isEn), null);
        }

        if (listener != null) {
            listener.onProgress(tempPart.length(), tempPart.length(), 96,
                    isEn ? "Verifying SHA-256 & RSA-2048 signature..." : "Đang kiểm định SHA-256 & chữ ký số bảo mật...");
        }

        String gateFailure = runFourGateApkAudit(ctx, tempPart, release, isEn);
        if (gateFailure != null) {
            tempPart.delete();
            return new DownloadResult(false, false, "SECURITY_VERIFICATION_FAILED", gateFailure, null);
        }

        if (finalApk.exists()) finalApk.delete();
        if (!tempPart.renameTo(finalApk)) {
            try { copyFileBytes(tempPart, finalApk); tempPart.delete(); }
            catch (IOException copyEx) {
                return new DownloadResult(false, false, "STAGING_WRITE_ERROR",
                        isEn ? "Cannot write installer package to local cache." : "Không thể ghi tệp cài đặt vào bộ nhớ tạm.", null);
            }
        }

        rememberVerifiedStagedApk(ctx, finalApk.getName(), release.versionCode, release.semVer);
        if (listener != null) {
            listener.onProgress(finalApk.length(), finalApk.length(), 100,
                    isEn ? "Security signature verified — Ready to install!" : "Đã xác thực chữ ký bảo mật — Sẵn sàng cài đặt!");
        }
        return new DownloadResult(true, false, "OK",
                isEn ? "Software update verified cleanly." : "Đã xác thực toàn vẹn gói cập nhật phần mềm.", finalApk);
    }

    private static DownloadResult downloadStealthChunkedOrLegacy(
            Context ctx, OtaReleaseInfo release, SecureSessionStore.StaffSession session,
            File destFile, boolean isEn, DownloadProgressListener listener) throws IOException, JSONException {
        if (listener != null) {
            listener.onProgress(0L, release.fileSizeBytes, 8,
                    isEn ? "Downloading encrypted software package..." : "Đang tải gói cập nhật phần mềm bảo mật...");
        }
        long offsetBytes = 0L;
        boolean forceChunkMode = release.fileSizeBytes > StaffConfig.UPLOAD_CHUNK_THRESHOLD_BYTES;

        try (FileOutputStream fos = new FileOutputStream(destFile, false)) {
            for (int partGuard = 0; partGuard < 32; partGuard++) {
                JSONObject req = new JSONObject();
                req.put("action", "apk96_download_ota_chunk_v96");
                attachCommonRequestFields(ctx, req, session);
                req.put("releaseId", release.releaseId);
                req.put("targetVersionCode", release.versionCode);
                req.put("offsetBytes", offsetBytes);
                req.put("chunkBytes", StaffConfig.UPLOAD_MAX_CHUNK_BYTES);
                req.put("forceChunk", forceChunkMode);

                JSONObject resp = RelayApiClient.postJsonToRelay(ctx, req);
                String code = resp.optString("code", resp.optString("errorCode", "")).trim();
                String errMsg = resp.optString("error", resp.optString("message", "")).trim();

                if (resp.optBoolean("revoked", false) || "SESSION_REVOKED".equalsIgnoreCase(code)
                        || "ACCOUNT_LOCKED".equalsIgnoreCase(code)) {
                    return new DownloadResult(false, true, "SESSION_REVOKED",
                            StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn), null);
                }
                if (!resp.optBoolean("ok", false) && offsetBytes == 0L && isUnknownActionResponse(code, errMsg)) {
                    fos.close();
                    return downloadLegacyFallbackQuiet(ctx, release, session, destFile, isEn, listener);
                }
                if (!resp.optBoolean("ok", false)) {
                    throw new IOException(StaffConfig.scrubEndpointAndOtaSecrets(errMsg, isEn));
                }

                String b64 = resp.optString("chunkBase64", resp.optString("fileBase64", "")).trim();
                if (b64.isEmpty()) throw new IOException(isEn ? "Empty package stream." : "Luồng dữ liệu gói cập nhật bị rỗng.");

                byte[] sliceBytes;
                try { sliceBytes = StaffConfig.decodeFlexibleBase64(b64.replaceAll("\\s+", "")); }
                catch (IllegalArgumentException b64Ex) {
                    throw new IOException(isEn ? "Corrupted package encoding." : "Dữ liệu gói tải về bị lỗi mã hóa.");
                }
                if (sliceBytes.length == 0) throw new IOException(isEn ? "Zero-byte segment." : "Mảnh dữ liệu tải về rỗng.");
                if (offsetBytes + sliceBytes.length > MAX_APK_SIZE_BYTES) {
                    throw new IOException(isEn ? "Package exceeded 64 MB cap." : "Gói cập nhật vượt giới hạn 64 MB.");
                }

                fos.write(sliceBytes);
                offsetBytes += sliceBytes.length;

                long expectedTotal = resp.optLong("totalSizeBytes", release.fileSizeBytes);
                if (expectedTotal <= 0L) expectedTotal = offsetBytes;
                boolean eof = resp.optBoolean("eof", offsetBytes >= expectedTotal);

                if (listener != null) {
                    int pct = expectedTotal > 0L ? (int) Math.min(94L, 10L + (offsetBytes * 84L) / expectedTotal) : 75;
                    listener.onProgress(offsetBytes, expectedTotal, pct,
                            isEn ? "Downloading software update..." : "Đang tải gói cập nhật phần mềm...");
                }
                if (eof) { fos.flush(); return null; }
                forceChunkMode = true;
            }
        }
        throw new IOException(isEn ? "Package exceeded maximum chunk count." : "Gói cập nhật vượt quá số mảnh cho phép.");
    }

    private static DownloadResult downloadLegacyFallbackQuiet(
            Context ctx, OtaReleaseInfo release, SecureSessionStore.StaffSession session,
            File destFile, boolean isEn, DownloadProgressListener listener) throws IOException, JSONException {
        if (release.transientLegacyStream.startsWith("https://")) {
            try {
                downloadHttpsBinaryQuiet(release.transientLegacyStream, destFile, release.fileSizeBytes, isEn, listener);
                return null;
            } catch (IOException ignoredFallback) { if (destFile.exists()) destFile.delete(); }
        }
        JSONObject req = new JSONObject();
        req.put("action", "download_staff_apk_ota");
        req.put("channel", StaffConfig.OTA_RELEASE_CHANNEL);
        attachCommonRequestFields(ctx, req, session);
        req.put("releaseId", release.releaseId);
        req.put("semVer", release.semVer);
        if (!release.transientLegacyRef.isEmpty()) req.put("driveFileId", release.transientLegacyRef);

        JSONObject resp = RelayApiClient.postJsonToRelay(ctx, req);
        String code = resp.optString("code", resp.optString("errorCode", "")).trim();
        if (resp.optBoolean("revoked", false) || "SESSION_REVOKED".equalsIgnoreCase(code)
                || "ACCOUNT_LOCKED".equalsIgnoreCase(code)) {
            return new DownloadResult(false, true, "SESSION_REVOKED",
                    StaffConfig.scrubEndpointAndOtaSecrets(resp.optString("message", ""), isEn), null);
        }
        if (!resp.optBoolean("ok", false) && "USE_EXTERNAL_CDN".equalsIgnoreCase(code)) {
            String streamUrl = resp.optString("externalCdnUrl", "").trim();
            if (streamUrl.startsWith("https://")) {
                downloadHttpsBinaryQuiet(streamUrl, destFile, release.fileSizeBytes, isEn, listener);
                return null;
            }
        }
        if (!resp.optBoolean("ok", false)) {
            throw new IOException(StaffConfig.scrubEndpointAndOtaSecrets(
                    resp.optString("error", resp.optString("message", "")), isEn));
        }
        String b64 = resp.optString("fileBase64", resp.optString("dataBase64", "")).trim();
        if (b64.isEmpty()) throw new IOException(isEn ? "Empty package data." : "Không nhận được dữ liệu gói cập nhật.");

        byte[] apkBytes = StaffConfig.decodeFlexibleBase64(b64.replaceAll("\\s+", ""));
        if (apkBytes.length > MAX_APK_SIZE_BYTES) throw new IOException("Package exceeded 64 MB cap.");
        try (FileOutputStream fos = new FileOutputStream(destFile, false)) { fos.write(apkBytes); fos.flush(); }
        if (listener != null) {
            listener.onProgress(apkBytes.length, apkBytes.length, 92,
                    isEn ? "Preparing security verification..." : "Đang chuẩn bị xác thực chữ ký bảo mật...");
        }
        return null;
    }

    private static void downloadHttpsBinaryQuiet(String httpsUrl, File destFile, long expectedBytes,
                                                 boolean isEn, DownloadProgressListener listener) throws IOException {
        String currentUrl = httpsUrl;
        for (int hop = 0; hop <= MAX_STREAM_REDIRECTS; hop++) {
            URL url = new URL(currentUrl);
            if (!"https".equalsIgnoreCase(url.getProtocol())) throw new IOException("Blocked non-HTTPS stream.");
            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(STREAM_CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(STREAM_READ_TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream, */*");
            conn.setRequestProperty("User-Agent", "AnNguyenStaffMobile/" + StaffConfig.APP_SEMVER);

            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) throw new IOException("Interrupted redirect.");
                currentUrl = new URL(url, loc.trim()).toString();
                continue;
            }
            if (code < 200 || code >= 300) { conn.disconnect(); throw new IOException("HTTP " + code); }

            long contentLen = conn.getContentLengthLong();
            long total = contentLen > 0L ? contentLen : expectedBytes;
            try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(destFile, false)) {
                byte[] buf = new byte[8192];
                long downloaded = 0L;
                int lastPct = -1, n;
                while ((n = is.read(buf)) != -1) {
                    downloaded += n;
                    if (downloaded > MAX_APK_SIZE_BYTES) throw new IOException("Package exceeded 64 MB cap.");
                    fos.write(buf, 0, n);
                    if (listener != null) {
                        int pct = total > 0L ? (int) Math.min(94L, (downloaded * 94L) / total) : 50;
                        if (pct != lastPct) {
                            lastPct = pct;
                            listener.onProgress(downloaded, total, pct,
                                    isEn ? "Downloading software update..." : "Đang tải gói cập nhật phần mềm...");
                        }
                    }
                }
                fos.flush();
            } finally { conn.disconnect(); }
            return;
        }
        throw new IOException("Too many redirects.");
    }

    private static String runFourGateApkAudit(Context ctx, File apkFile, OtaReleaseInfo release, boolean isEn) {
        if (apkFile == null || !apkFile.isFile() || apkFile.length() < 64L) {
            return isEn ? "Gate 1 Failed: Package is empty." : "Kiểm định 1 thất bại: Tệp tải về bị rỗng.";
        }
        byte[] head = new byte[4];
        try (FileInputStream fis = new FileInputStream(apkFile)) {
            if (fis.read(head) != 4 || head[0] != 0x50 || head[1] != 0x4B || head[2] != 0x03 || head[3] != 0x04) {
                return isEn ? "Gate 1 Failed: Invalid APK header." : "Kiểm định 1 thất bại: Định dạng APK không hợp lệ.";
            }
        } catch (IOException e) { return isEn ? "Gate 1 I/O Error." : "Lỗi đọc tệp kiểm định."; }

        long actualSize = apkFile.length();
        if (release.fileSizeBytes > 0L && actualSize != release.fileSizeBytes) {
            return isEn ? ("Gate 2 Failed: Size mismatch (" + actualSize + "/" + release.fileSizeBytes + " B).")
                    : ("Kiểm định 2 thất bại: Sai lệch dung lượng (" + actualSize + "/" + release.fileSizeBytes + " byte).");
        }
        String actualSha256;
        try { actualSha256 = computeFileSha256Upper(apkFile); }
        catch (IOException | NoSuchAlgorithmException e) {
            return isEn ? "Gate 3 Hash Error." : "Lỗi tính mã băm SHA-256.";
        }
        if (!actualSha256.equalsIgnoreCase(release.sha256HexUpper)) {
            return isEn ? "Gate 3 Failed: SHA-256 mismatch!" : "Kiểm định 3 thất bại: Mã băm SHA-256 không khớp!";
        }
        try {
            if (!StaffConfig.verifyOtaPackageSignature(ctx, release.versionCode, release.semVer,
                    actualSha256, actualSize, release.rsaSignatureB64u)) {
                return isEn ? "Gate 4 Failed: Invalid RSA-2048 signature!"
                        : "Kiểm định 4 thất bại: Chữ ký số bảo mật RSA-2048 không hợp lệ!";
            }
        } catch (GeneralSecurityException secEx) {
            return isEn ? "Gate 4 RSA Key Error." : "Kiểm định 4: Lỗi khóa chữ ký RSA-2048.";
        }
        return null;
    }

    private static boolean verifyExistingFileCryptographically(Context ctx, File apkFile, OtaReleaseInfo release) {
        return runFourGateApkAudit(ctx, apkFile, release, false) == null;
    }

    public static String computeFileSha256Upper(File f) throws IOException, NoSuchAlgorithmException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) md.update(buf, 0, n);
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format(Locale.US, "%02X", b & 0xFF));
        return sb.toString();
    }

    private static void copyFileBytes(File src, File dst) throws IOException {
        try (FileInputStream fis = new FileInputStream(src); FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) fos.write(buf, 0, n);
            fos.flush();
        }
    }

    public static boolean canInstallPackagesNow(Context ctx) {
        return ctx.getPackageManager().canRequestPackageInstalls();
    }

    public static void openUnknownSourcesSettings(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        try {
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName())));
        } catch (ActivityNotFoundException fallbackEx) {
            activity.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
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
            if (stagedCode > 0 && stagedCode <= StaffConfig.APP_VERSION_CODE) clearStagedApkRecord(ctx);
            return null;
        }
        File f = new File(ApkFileProvider.getOtaStagingDir(ctx), name);
        if (!f.isFile() || f.length() < 64L) { clearStagedApkRecord(ctx); return null; }
        return f;
    }

    public static String getReadyStagedSemVer(Context ctx) { return prefs(ctx).getString(KEY_STAGED_APK_SEMVER, ""); }

    public static void clearStagedApkRecord(Context ctx) {
        prefs(ctx).edit().remove(KEY_STAGED_APK_FILENAME).remove(KEY_STAGED_APK_VERCODE).remove(KEY_STAGED_APK_SEMVER).apply();
        ApkFileProvider.cleanOldStagedApks(ctx, null);
    }

    public static boolean triggerInstallOrRequestPermission(Activity activity, File verifiedApkFile) throws IOException {
        if (activity == null || activity.isFinishing() || verifiedApkFile == null || !verifiedApkFile.isFile()) {
            throw new IOException("Verified APK file not found.");
        }
        if (!canInstallPackagesNow(activity)) { openUnknownSourcesSettings(activity); return false; }
        activity.startActivity(ApkFileProvider.buildInstallApkIntent(activity, verifiedApkFile));
        return true;
    }

    public static String buildDiagnosticSummary(Context ctx, boolean isEn) {
        return isEn ? ("Version v" + StaffConfig.APP_SEMVER + " · Auto-checks every 4h (next: " + formatNextFourHourDisplay() + ")")
                : ("Phiên bản v" + StaffConfig.APP_SEMVER + " · Tự kiểm tra mỗi 4 tiếng (mốc kế: " + formatNextFourHourDisplay() + ")");
    }
}
