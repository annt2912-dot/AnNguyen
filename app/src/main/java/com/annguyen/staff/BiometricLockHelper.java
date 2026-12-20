package com.annguyen.staff;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.hardware.fingerprint.FingerprintManager;
import android.os.Build;
import android.os.CancellationSignal;

import java.util.concurrent.Executor;

/**
 * Tro ly mo khoa Sinh trac hoc (Van tay / Khuon mat) thuan Android Framework SDK:
 * - Khong can thu vien androidx.biometric.
 * - Ho tro BiometricPrompt he thong tren Android 9.0+ (API 28+) va tu dong chuyen muot ve PIN 6 so
 *   tren thiet bi Android 8.0/8.1 hoac may chua dang ky van tay.
 */
public final class BiometricLockHelper {

    public interface AuthCallback {
        void onBiometricSucceeded();
        void onBiometricStatus(String message);
        void onBiometricFallbackToPin();
    }

    private BiometricLockHelper() {}

    public static boolean isSystemBiometricPromptSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P;
    }

    public static boolean isBiometricHardwareAndEnrolled(Context ctx) {
        KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
        if (km == null || !km.isKeyguardSecure()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return checkBiometricManagerApi29(ctx);
        }
        return checkLegacyFingerprintEnrolled(ctx);
    }

    @TargetApi(Build.VERSION_CODES.Q)
    private static boolean checkBiometricManagerApi29(Context ctx) {
        try {
            BiometricManager bm = ctx.getSystemService(BiometricManager.class);
            if (bm != null) {
                return bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS;
            }
        } catch (SecurityException | NoSuchMethodError ignored) {
        }
        return checkLegacyFingerprintEnrolled(ctx);
    }

    @SuppressWarnings("deprecation")
    private static boolean checkLegacyFingerprintEnrolled(Context ctx) {
        try {
            FingerprintManager fm = (FingerprintManager) ctx.getSystemService(Context.FINGERPRINT_SERVICE);
            return fm != null && fm.isHardwareDetected() && fm.hasEnrolledFingerprints();
        } catch (SecurityException ignored) {
            return false;
        }
    }

    public static boolean canUseBiometricUnlock(Context ctx) {
        return isSystemBiometricPromptSupported() && isBiometricHardwareAndEnrolled(ctx);
    }

    public static CancellationSignal promptBiometricUnlock(
            final Activity activity,
            final boolean isEn,
            final AuthCallback callback) {

        if (activity == null || activity.isFinishing()) {
            return null;
        }
        if (!canUseBiometricUnlock(activity)) {
            if (callback != null) {
                callback.onBiometricFallbackToPin();
            }
            return null;
        }
        return launchBiometricPromptApi28(activity, isEn, callback);
    }

    @TargetApi(Build.VERSION_CODES.P)
    private static CancellationSignal launchBiometricPromptApi28(
            final Activity activity,
            final boolean isEn,
            final AuthCallback callback) {

        final Executor mainExecutor = new Executor() {
            @Override
            public void execute(Runnable command) {
                activity.runOnUiThread(command);
            }
        };

        String title = isEn ? "Unlock An Nguyen Staff" : "Mở khóa An Nguyên Staff";
        String subtitle = LegalInfo.AN_COMPANY_NAME_VI;
        String desc = isEn
                ? "Verify your fingerprint or face to resume your encrypted work session"
                : "Xác thực vân tay hoặc khuôn mặt để mở phiên làm việc nội bộ";
        String negText = isEn ? "Use 6-Digit PIN" : "Nhập mã PIN 6 số";

        try {
            BiometricPrompt prompt = new BiometricPrompt.Builder(activity)
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setDescription(desc)
                    .setNegativeButton(negText, mainExecutor, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            if (callback != null) {
                                callback.onBiometricFallbackToPin();
                            }
                        }
                    })
                    .build();

            CancellationSignal cancelSignal = new CancellationSignal();
            prompt.authenticate(cancelSignal, mainExecutor, new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    if (callback != null) {
                        callback.onBiometricSucceeded();
                    }
                }

                @Override
                public void onAuthenticationHelp(int helpCode, CharSequence helpString) {
                    if (callback != null && helpString != null) {
                        callback.onBiometricStatus(helpString.toString());
                    }
                }

                @Override
                public void onAuthenticationFailed() {
                    if (callback != null) {
                        callback.onBiometricStatus(
                                isEn ? "Biometric not recognized. Try again or enter your 6-digit PIN."
                                        : "Chưa nhận diện được sinh trắc học. Vui lòng thử lại hoặc nhập PIN 6 số."
                        );
                    }
                }

                @Override
                public void onAuthenticationError(int errorCode, CharSequence errString) {
                    if (callback != null) {
                        if (errString != null && errString.length() > 0) {
                            callback.onBiometricStatus(errString.toString());
                        }
                        callback.onBiometricFallbackToPin();
                    }
                }
            });
            return cancelSignal;
        } catch (RuntimeException ex) {
            if (callback != null) {
                callback.onBiometricFallbackToPin();
            }
            return null;
        }
    }
}
