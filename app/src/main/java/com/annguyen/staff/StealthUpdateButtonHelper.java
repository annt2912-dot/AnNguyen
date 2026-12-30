package com.annguyen.staff;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;

/**
 * Thanh phan Giao dien Cap nhat An Nguon v2.0.0 (Stealth Single-Button Updater):
 * - Hien thi DUY NHAT 01 nut bam "Kiem tra cap nhat" gon sach tren giao dien.
 * - An tuyet doi thong tin May chu, Link ket noi, Drive, Token va khong co hop thoai cai dat URL.
 * - Phoi hop dong bo voi lich chay ngam moi 4 tieng cua OtaUpdateManager & OtaEvenHourJobService.
 */
public final class StealthUpdateButtonHelper {

    private static final int COLOR_NAVY = Color.parseColor("#0F4C68");
    private static final int COLOR_TEAL = Color.parseColor("#007C92");
    private static final int COLOR_TEXT_DARK = Color.parseColor("#13262F");
    private static final int COLOR_TEXT_MUTED = Color.parseColor("#526873");
    private static final int COLOR_DANGER = Color.parseColor("#B42318");
    private static final int COLOR_WARN = Color.parseColor("#B54708");
    private static final int COLOR_SUCCESS_BG = Color.parseColor("#ECFDF3");
    private static final int COLOR_SUCCESS_BORDER = Color.parseColor("#6CE9A6");
    private static final int COLOR_SUCCESS_TEXT = Color.parseColor("#027A48");

    private static volatile boolean sManualCheckBusy = false;
    private static volatile boolean sDownloadBusy = false;
    private static volatile boolean sPendingInstallAfterSettings = false;
    private static AlertDialog sActiveModal = null;

    private StealthUpdateButtonHelper() {}

    public interface OnSessionRevokedListener {
        void onSessionRevoked(String cleanReason);
    }

    private static int dp(Context ctx, int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                value,
                ctx.getResources().getDisplayMetrics()
        );
    }

    private static GradientDrawable roundedBox(Context ctx, int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeDp > 0) {
            gd.setStroke(dp(ctx, strokeDp), stroke);
        }
        return gd;
    }

    /**
     * Goi trong Activity.onResume() de tu dong tiep tuc mo trinh cai dat ngay sau khi nhan vien
     * vua gat bat "Cho phep tu nguon nay" trong Cai dat Android va bam Quay lai.
     */
    public static boolean resumePendingInstallIfPermitted(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return false;
        }
        if (sPendingInstallAfterSettings && OtaUpdateManager.canInstallPackagesNow(activity)) {
            sPendingInstallAfterSettings = false;
            File readyApk = OtaUpdateManager.getReadyToInstallStagedApk(activity);
            if (readyApk != null) {
                launchInstallerInternal(activity, readyApk, StaffConfig.isEnglish(activity));
                return true;
            }
        }
        return false;
    }

    public static void dismissActiveModalQuietly() {
        if (sActiveModal != null) {
            try {
                if (sActiveModal.isShowing()) {
                    sActiveModal.dismiss();
                }
            } catch (RuntimeException ignored) {
            }
            sActiveModal = null;
        }
    }

    /**
     * Tao DUY NHAT 01 nut bam "Kiem tra cap nhat" (khong kem bat ky thong tin may chu hay link nao).
     * Neu phat hien da co ban moi luu trong bo nho dem, nut tu doi nhan sang "Cap nhat ban vX.Y.Z".
     */
    public static Button createSingleCheckUpdateButton(
            final Activity activity,
            final ExecutorService executor,
            final OnSessionRevokedListener revokedListener) {

        final boolean isEn = StaffConfig.isEnglish(activity);
        final Button btn = new Button(activity);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setPadding(dp(activity, 12), dp(activity, 4), dp(activity, 12), dp(activity, 4));
        btn.setMinimumHeight(dp(activity, 40));
        btn.setMinHeight(dp(activity, 40));

        applyButtonVisualState(activity, btn, isEn);

        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (activity.isFinishing() || sManualCheckBusy || sDownloadBusy) {
                    return;
                }
                triggerManualVersionCheck(activity, btn, executor, revokedListener);
            }
        });
        return btn;
    }

    public static void applyButtonVisualState(Context ctx, Button btn, boolean isEn) {
        if (ctx == null || btn == null) {
            return;
        }
        OtaUpdateManager.OtaReleaseInfo avail = OtaUpdateManager.getCachedAvailableRelease(ctx);
        if (avail != null) {
            btn.setText(isEn
                    ? ("📲 Update to v" + avail.semVer)
                    : ("📲 Cập nhật bản v" + avail.semVer));
            btn.setTextColor(COLOR_SUCCESS_TEXT);
            btn.setBackground(roundedBox(ctx, COLOR_SUCCESS_BG, 9, COLOR_SUCCESS_BORDER, 1));
        } else {
            btn.setText(isEn
                    ? "🔄 Check for Updates"
                    : "🔄 Kiểm tra cập nhật");
            btn.setTextColor(COLOR_TEAL);
            btn.setBackground(roundedBox(ctx, Color.parseColor("#EBF6F8"), 9, Color.parseColor("#A7D8E2"), 1));
        }
    }

    private static void triggerManualVersionCheck(
            final Activity activity,
            final Button triggerBtn,
            final ExecutorService executor,
            final OnSessionRevokedListener revokedListener) {

        final boolean isEn = StaffConfig.isEnglish(activity);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(activity);
        sManualCheckBusy = true;

        if (triggerBtn != null) {
            triggerBtn.setEnabled(false);
            triggerBtn.setText(isEn ? "⏳ Checking version..." : "⏳ Đang kiểm tra phiên bản...");
        }

        executor.execute(new Runnable() {
            @Override
            public void run() {
                final OtaUpdateManager.CheckResult res =
                        OtaUpdateManager.runManualButtonCheck(activity, sess, isEn);

                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        sManualCheckBusy = false;
                        if (activity.isFinishing()) {
                            return;
                        }
                        if (triggerBtn != null) {
                            triggerBtn.setEnabled(true);
                            applyButtonVisualState(activity, triggerBtn, isEn);
                        }

                        if (res.sessionRevoked) {
                            if (revokedListener != null) {
                                revokedListener.onSessionRevoked(res.message);
                            }
                            return;
                        }

                        if (res.updateAvailable && res.releaseInfo != null) {
                            showStealthUpdateModal(activity, res.releaseInfo, executor, revokedListener);
                            return;
                        }

                        String cleanMsg = res.ok
                                ? (isEn ? ("✓ Using the latest version (v" + StaffConfig.APP_SEMVER + ").")
                                : ("✓ Đang sử dụng phiên bản mới nhất (v" + StaffConfig.APP_SEMVER + ")."))
                                : StaffConfig.scrubEndpointAndOtaSecrets(res.message, isEn);
                        Toast.makeText(activity, cleanMsg, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    /**
     * Hop thoai nang cap gon sach (an moi thong tin may chu va nguon tai).
     */
    public static void showStealthUpdateModal(
            final Activity activity,
            final OtaUpdateManager.OtaReleaseInfo release,
            final ExecutorService executor,
            final OnSessionRevokedListener revokedListener) {

        if (activity == null || activity.isFinishing() || release == null) {
            return;
        }
        if (sActiveModal != null && sActiveModal.isShowing()) {
            return;
        }

        final boolean isEn = StaffConfig.isEnglish(activity);
        final SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(activity);
        final boolean mandatory = release.isMandatory;

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(activity, 18), dp(activity, 14), dp(activity, 18), dp(activity, 12));

        TextView tvBody = new TextView(activity);
        tvBody.setTextColor(COLOR_TEXT_DARK);
        tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        String headerText = mandatory
                ? (isEn ? ("Required update v" + release.semVer + " (Build " + release.versionCode + " · " + release.formatFileSize() + ").\n\nWhat's new:\n")
                : ("Bản cập nhật bắt buộc v" + release.semVer + " (Build " + release.versionCode + " · " + release.formatFileSize() + ").\n\nNội dung nâng cấp:\n"))
                : (isEn ? ("New version v" + release.semVer + " (Build " + release.versionCode + " · " + release.formatFileSize() + ") is ready.\n\nWhat's new:\n")
                : ("Phiên bản mới v" + release.semVer + " (Build " + release.versionCode + " · " + release.formatFileSize() + ") đã sẵn sàng.\n\nNội dung nâng cấp:\n"));
        tvBody.setText(headerText + release.getLocalizedNotes(isEn));
        box.addView(tvBody);

        final ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        LinearLayout.LayoutParams lpBar = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpBar.topMargin = dp(activity, 12);
        box.addView(bar, lpBar);

        final TextView tvProg = new TextView(activity);
        tvProg.setTextColor(COLOR_TEXT_MUTED);
        tvProg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvProg.setPadding(0, dp(activity, 4), 0, dp(activity, 10));
        tvProg.setText(isEn
                ? "Digital signature verified automatically before installation."
                : "Tự động kiểm định chữ ký bảo mật trước khi cài đặt.");
        box.addView(tvProg);

        final Button btnInstall = new Button(activity);
        btnInstall.setAllCaps(false);
        btnInstall.setTextColor(Color.WHITE);
        btnInstall.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        btnInstall.setTypeface(Typeface.DEFAULT_BOLD);
        int mainColor = mandatory ? COLOR_WARN : COLOR_TEAL;
        btnInstall.setBackground(roundedBox(activity, mainColor, 10, mainColor, 0));
        btnInstall.setText(isEn
                ? ("⬇️ Download & Update to v" + release.semVer)
                : ("⬇️ Tải & Cập nhật lên v" + release.semVer));

        btnInstall.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (sDownloadBusy) {
                    return;
                }
                File ready = OtaUpdateManager.getReadyToInstallStagedApk(activity);
                if (ready != null && release.semVer.equals(OtaUpdateManager.getReadyStagedSemVer(activity))) {
                    launchInstallerInternal(activity, ready, isEn);
                } else {
                    startDownloadAndInstallInternal(activity, release, sess, bar, tvProg, btnInstall, executor, revokedListener);
                }
            }
        });
        box.addView(btnInstall, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 45)));

        if (!mandatory) {
            Button btnLater = new Button(activity);
            btnLater.setAllCaps(false);
            btnLater.setText(isEn ? "Later" : "Để sau");
            btnLater.setTextColor(COLOR_NAVY);
            btnLater.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            btnLater.setTypeface(Typeface.DEFAULT_BOLD);
            btnLater.setBackground(roundedBox(activity, Color.parseColor("#F2F6F8"), 9, Color.parseColor("#CFDCE2"), 1));
            LinearLayout.LayoutParams lpLater = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 38));
            lpLater.topMargin = dp(activity, 8);
            btnLater.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    OtaUpdateManager.markOptionalUpdateDismissed(activity, release.versionCode);
                    dismissActiveModalQuietly();
                }
            });
            box.addView(btnLater, lpLater);
        }

        String title = mandatory
                ? (isEn ? "⚠️ Required Software Update" : "⚠️ Cập nhật Phần mềm Bắt buộc")
                : (isEn ? "📲 Software Update Available" : "📲 Có Phiên bản Phần mềm Mới");

        sActiveModal = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(box)
                .setCancelable(!mandatory)
                .create();
        sActiveModal.show();
    }

    private static void startDownloadAndInstallInternal(
            final Activity activity,
            final OtaUpdateManager.OtaReleaseInfo release,
            final SecureSessionStore.StaffSession sess,
            final ProgressBar bar,
            final TextView tvProg,
            final Button btnAction,
            final ExecutorService executor,
            final OnSessionRevokedListener revokedListener) {

        final boolean isEn = StaffConfig.isEnglish(activity);
        sDownloadBusy = true;
        btnAction.setEnabled(false);
        bar.setProgress(5);
        tvProg.setTextColor(COLOR_TEAL);
        tvProg.setText(isEn ? "5% — Preparing update package..." : "5% — Đang chuẩn bị tải gói cập nhật...");

        executor.execute(new Runnable() {
            @Override
            public void run() {
                final OtaUpdateManager.DownloadResult dl = OtaUpdateManager.downloadAndVerifyRelease(
                        activity,
                        release,
                        sess,
                        isEn,
                        new OtaUpdateManager.DownloadProgressListener() {
                            @Override
                            public void onProgress(long downloadedBytes, long totalBytes, final int percent, final String stageLabel) {
                                activity.runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (activity.isFinishing()) {
                                            return;
                                        }
                                        bar.setProgress(percent);
                                        tvProg.setTextColor(COLOR_TEAL);
                                        tvProg.setText(percent + "% — " + stageLabel);
                                    }
                                });
                            }
                        }
                );

                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        sDownloadBusy = false;
                        if (activity.isFinishing()) {
                            return;
                        }
                        btnAction.setEnabled(true);

                        if (dl.sessionRevoked) {
                            dismissActiveModalQuietly();
                            if (revokedListener != null) {
                                revokedListener.onSessionRevoked(dl.message);
                            }
                            return;
                        }

                        if (!dl.ok || dl.verifiedApkFile == null) {
                            tvProg.setTextColor(COLOR_DANGER);
                            tvProg.setText("❌ " + StaffConfig.scrubEndpointAndOtaSecrets(dl.message, isEn));
                            return;
                        }

                        if (!release.isMandatory) {
                            dismissActiveModalQuietly();
                        }
                        launchInstallerInternal(activity, dl.verifiedApkFile, isEn);
                    }
                });
            }
        });
    }

    private static void launchInstallerInternal(Activity activity, File verifiedApkFile, boolean isEn) {
        try {
            boolean launched = OtaUpdateManager.triggerInstallOrRequestPermission(activity, verifiedApkFile);
            if (!launched) {
                sPendingInstallAfterSettings = true;
                Toast.makeText(
                        activity,
                        isEn ? "Enable 'Allow from this source' once, then tap Back to install automatically."
                                : "Hãy gạt bật 'Cho phép từ nguồn này' 1 lần rồi bấm Quay lại để máy tự cài đặt.",
                        Toast.LENGTH_LONG
                ).show();
            } else {
                sPendingInstallAfterSettings = false;
            }
        } catch (IOException ioEx) {
            Toast.makeText(
                    activity,
                    isEn ? "Unable to open Android package installer."
                            : "Không mở được trình cài đặt gói của hệ điều hành.",
                    Toast.LENGTH_LONG
            ).show();
        }
    }
}
