package com.annguyen.staff;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Bo Quan ly Quyen Co ban He dieu hanh Android (Giai doan 1 & 2 - v1.5.0 Build 7):
 * - Ngay khi nguoi dung mo ung dung, he dieu hanh Android tu dong bat hop thoai hoi cap quyen co ban:
 *   1) POST_NOTIFICATIONS (Android 13+): Thong bao ban cap nhat OTA ngam & canh bao dieu hanh.
 *   2) CAMERA                          : Chup Bien ban Ban giao (BBNT) & Tem Serial thiet bi y te.
 *   3) READ_MEDIA_IMAGES / READ_EXTERNAL_STORAGE (<= Android 12): Dinh kem anh chung tu day Drive.
 * - Phoi hop muot voi BiometricPrompt tren AuthActivity (doi hop thoai xin quyen cua OS dong xong
 *   moi bat mo khoa Van tay de khong bi de hop thoai).
 * - Giu sach 100% cac quyen nhay cam Ngan hang (0 Accessibility, 0 Overlay, 0 All-Files Access).
 */
public final class AppPermissionsHelper {

    public static final int REQ_STARTUP_BASIC_PERMS = 5101;
    public static final int REQ_CAMERA_FOR_VOUCHER = 5102;
    public static final int REQ_MEDIA_FOR_VOUCHER = 5103;
    public static final int REQ_MANUAL_REGRANT_PERMS = 5104;

    private static volatile boolean sPromptedThisProcessSession = false;

    private AppPermissionsHelper() {}

    public static String[] getRequiredBasicRuntimePermissions() {
        if (Build.VERSION.SDK_INT >= 33) {
            return new String[]{
                    Manifest.permission.POST_NOTIFICATIONS,
                    Manifest.permission.CAMERA,
                    Manifest.permission.READ_MEDIA_IMAGES
            };
        }
        return new String[]{
                Manifest.permission.CAMERA,
                Manifest.permission.READ_EXTERNAL_STORAGE
        };
    }

    public static String[] getMissingBasicPermissions(Context ctx) {
        if (ctx == null) {
            return new String[0];
        }
        String[] required = getRequiredBasicRuntimePermissions();
        List<String> missing = new ArrayList<String>();
        for (String perm : required) {
            if (ctx.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                missing.add(perm);
            }
        }
        return missing.toArray(new String[0]);
    }

    public static boolean hasAllBasicPermissions(Context ctx) {
        return getMissingBasicPermissions(ctx).length == 0;
    }

    public static boolean shouldDeferBiometricForStartupPermissions(Context ctx) {
        return !sPromptedThisProcessSession && getMissingBasicPermissions(ctx).length > 0;
    }

    public static boolean hasNotificationPermission(Context ctx) {
        if (ctx == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            return ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public static boolean hasCameraPermission(Context ctx) {
        if (ctx == null) {
            return false;
        }
        return ctx.checkSelfPermission(Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasMediaReadPermission(Context ctx) {
        if (ctx == null) {
            return false;
        }
        String perm = (Build.VERSION.SDK_INT >= 33)
                ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Goi ngay khi Activity khoi dong (AuthActivity / MainActivity).
     * He dieu hanh Android se tu dong hien thi hop thoai cap quyen chinh thuc cho cac quyen chua duoc cap,
     * chi hoi 1 luot moi phien mo app de khong bao gio bi lap onResume() neu nguoi dung bam Tu choi.
     */
    public static void promptBasicPermissionsOnStartupIfNeeded(final Activity activity) {
        if (activity == null || activity.isFinishing() || sPromptedThisProcessSession) {
            return;
        }
        final String[] missing = getMissingBasicPermissions(activity);
        if (missing.length == 0) {
            sPromptedThisProcessSession = true;
            return;
        }
        sPromptedThisProcessSession = true;

        View decor = (activity.getWindow() != null) ? activity.getWindow().getDecorView() : null;
        if (decor != null) {
            decor.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!activity.isFinishing()) {
                        String[] stillMissing = getMissingBasicPermissions(activity);
                        if (stillMissing.length > 0) {
                            activity.requestPermissions(stillMissing, REQ_STARTUP_BASIC_PERMS);
                        }
                    }
                }
            }, 220L);
        } else {
            activity.requestPermissions(missing, REQ_STARTUP_BASIC_PERMS);
        }
    }

    /**
     * Dung khi nguoi dung chu dong bam nut cap quyen bo sung (neu lan dau da bam Tu choi).
     */
    public static void requestMissingOrOpenSettings(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        String[] missing = getMissingBasicPermissions(activity);
        if (missing.length == 0) {
            openAppSystemSettings(activity);
            return;
        }
        boolean canShowSystemDialog = false;
        for (String p : missing) {
            if (activity.shouldShowRequestPermissionRationale(p)) {
                canShowSystemDialog = true;
                break;
            }
        }
        if (canShowSystemDialog) {
            activity.requestPermissions(missing, REQ_MANUAL_REGRANT_PERMS);
        } else {
            openAppSystemSettings(activity);
        }
    }

    public static void openAppSystemSettings(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        try {
            Intent i = new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + activity.getPackageName())
            );
            activity.startActivity(i);
        } catch (ActivityNotFoundException fallback) {
            activity.startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    public static boolean ensureCameraPermissionOrRequest(Activity activity) {
        if (activity == null) {
            return false;
        }
        if (hasCameraPermission(activity)) {
            return true;
        }
        activity.requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_FOR_VOUCHER);
        return false;
    }

    public static boolean ensureMediaPermissionOrRequest(Activity activity) {
        if (activity == null) {
            return false;
        }
        if (hasMediaReadPermission(activity)) {
            return true;
        }
        String perm = (Build.VERSION.SDK_INT >= 33)
                ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        activity.requestPermissions(new String[]{perm}, REQ_MEDIA_FOR_VOUCHER);
        return false;
    }

    public static String buildPermissionsStatusSummary(Context ctx, boolean isEn) {
        boolean notifOk = hasNotificationPermission(ctx);
        boolean camOk = hasCameraPermission(ctx);
        boolean mediaOk = hasMediaReadPermission(ctx);
        if (isEn) {
            return "Basic OS Permissions: Notifications " + (notifOk ? "✓" : "⚠")
                    + " · Camera " + (camOk ? "✓" : "⚠")
                    + " · Photos " + (mediaOk ? "✓" : "⚠");
        }
        return "Quyền cơ bản HĐH: Thông báo " + (notifOk ? "✓" : "⚠")
                + " · Máy ảnh " + (camOk ? "✓" : "⚠")
                + " · Ảnh chứng từ " + (mediaOk ? "✓" : "⚠");
    }

    public static void resetSessionPromptFlagForTesting() {
        sPromptedThisProcessSession = false;
    }
}
