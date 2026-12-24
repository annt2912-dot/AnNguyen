package com.annguyen.staff;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;

import java.util.concurrent.Executor;

/**
 * Tro ly Mo khoa Sinh trac hoc (Van tay / Khuon mat) thuan SDK Android (minSdk 26 -> targetSdk 34).
 * - Khong phu thuoc thu vien AndroidX ngoai, giu dung luong APK sieu gon va sach quyen ngan hang.
 * - Chi dung quyen an toan android.permission.USE_BIOMETRIC.
 */
public final class BiometricLockHelper {

    public interface Callback {
        void onAuthenticated();
        void onFallbackToPin(String message);
    }

    private BiometricLockHelper() {
    }

    public static boolean isBiometricAvailable(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            BiometricManager bm = (BiometricManager) ctx.getSystemService(Context.BIOMETRIC_SERVICE);
            if (bm == null) {
                return false;
            }
            return bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS;
        }
        return ctx.getPackageManager().hasSystemFeature("android.hardware.fingerprint");
    }

    public static void promptBiometricUnlock(
            final Activity activity,
            final boolean isEn,
            final Callback callback) {
        if (activity == null || callback == null) {
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !isBiometricAvailable(activity)) {
            callback.onFallbackToPin(isEn
                    ? "Enter your 6-digit PIN to unlock."
                    : "Nhập mã PIN 6 số nội bộ để mở khóa.");
            return;
        }

        try {
            Executor mainExecutor = new Executor() {
                @Override
                public void execute(Runnable command) {
                    activity.runOnUiThread(command);
                }
            };

            BiometricPrompt prompt = new BiometricPrompt.Builder(activity)
                    .setTitle(isEn ? "Unlock An Nguyen Staff" : "Mở khóa An Nguyên Staff")
                    .setSubtitle(isEn
                            ? "Verify Fingerprint / Face to resume your workspace"
                            : "Xác thực Vân tay / Khuôn mặt để tiếp tục phiên làm việc")
                    .setNegativeButton(
                            isEn ? "Use 6-digit PIN" : "Dùng Mã PIN 6 số",
                            mainExecutor,
                            new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                    callback.onFallbackToPin("");
                                }
                            })
                    .build();

            CancellationSignal cancelSignal = new CancellationSignal();
            prompt.authenticate(cancelSignal, mainExecutor, new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    super.onAuthenticationSucceeded(result);
                    SecureSessionStore.markUnlockedNow(activity);
                    callback.onAuthenticated();
                }

                @Override
                public void onAuthenticationError(int errorCode, CharSequence errString) {
                    super.onAuthenticationError(errorCode, errString);
                    callback.onFallbackToPin(errString != null ? errString.toString() : "");
                }

                @Override
                public void onAuthenticationFailed() {
                    super.onAuthenticationFailed();
                }
            });
        } catch (RuntimeException ex) {
            callback.onFallbackToPin(ex.getMessage());
        }
    }
}
