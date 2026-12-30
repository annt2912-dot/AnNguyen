package com.annguyen.staff;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;

import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dich vu He dieu hanh chay ngam moi 4 tieng (00:00, 04:00, 08:00, 12:00, 16:00, 20:00) - v2.0.0:
 * - Giu nguyen ten lop OtaEvenHourJobService da khai bao trong AndroidManifest.xml de tuong thich
 *   cai de truc tiep va giu sach RASP Ngan hang (0 quyen nhay cam, chi dung JobScheduler).
 * - Tu dong kiem tra phien ban moi an nguon (ANMAPK1 RSA-2048) moi 4 tieng va day Thong bao he thong.
 * - Tu dong goi bao tri kho du lieu tam cuc bo (don Mail > 15 ngay & Tai nguyen > 30 ngay) khi co mat.
 */
public final class OtaEvenHourJobService extends JobService {

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean cancelled = false;

    @Override
    public boolean onStartJob(final JobParameters params) {
        cancelled = false;
        final Context appCtx = getApplicationContext();
        StaffConfig.purgeLegacyCustomOverrides(appCtx);
        OtaUpdateManager.scheduleNextFourHourBackgroundCheck(appCtx);

        worker.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!cancelled) {
                        OtaUpdateManager.runSilentFourHourCheck(appCtx, true);
                    }
                    if (!cancelled) {
                        runOptionalVaultMaintenanceQuietly(appCtx);
                    }
                } finally {
                    jobFinished(params, false);
                }
            }
        });
        return true;
    }

    /**
     * Tu dong kich hoat don dep kho tam cuc bo (Mail 15 ngay / Tai nguyen 30 ngay)
     * cua Giai doan 3 ngay khi lop StaffLocalVaultDbV96 duoc nap vao du an.
     */
    private static void runOptionalVaultMaintenanceQuietly(Context appCtx) {
        try {
            Class<?> vaultCls = Class.forName("com.annguyen.staff.StaffLocalVaultDbV96");
            Method getInst = vaultCls.getMethod("getInstance", Context.class);
            Object vaultObj = getInst.invoke(null, appCtx);
            if (vaultObj != null) {
                Method sweep = vaultCls.getMethod("purgeExpiredMail15dAndResources30d", Context.class);
                sweep.invoke(vaultObj, appCtx);
            }
        } catch (Throwable ignored) {
            // Se tu dong kich hoat ngay khi Giai doan 3 nap StaffLocalVaultDbV96.java
        }
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        cancelled = true;
        OtaUpdateManager.scheduleNextFourHourBackgroundCheck(getApplicationContext());
        return false;
    }

    @Override
    public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
