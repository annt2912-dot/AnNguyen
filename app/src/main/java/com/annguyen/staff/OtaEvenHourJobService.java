package com.annguyen.staff;

import android.app.job.JobParameters;
import android.app.job.JobService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dich vu He dieu hanh chay ngam kiem tra OTA theo moc Gio Chan (00:00, 02:00, 04:00 ... 22:00):
 * - Su dung JobScheduler thuan Android SDK (0 thu vien ngoai, 0 quyen nhay cam Ngan hang).
 * - Ngay khi thuc thi tai moc gio chan, tu dong dat tiep moc gio chan +2 tieng ke tiep va
 *   day Thong bao he thong (Notification) neu phat hien ban phat hanh ANMAPK1 moi.
 */
public final class OtaEvenHourJobService extends JobService {

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean cancelled = false;

    @Override
    public boolean onStartJob(final JobParameters params) {
        cancelled = false;
        OtaUpdateManager.scheduleNextEvenHourBackgroundCheck(getApplicationContext());

        worker.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!cancelled) {
                        OtaUpdateManager.runSilentEvenHourCheck(getApplicationContext(), true);
                    }
                } finally {
                    jobFinished(params, false);
                }
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        cancelled = true;
        OtaUpdateManager.scheduleNextEvenHourBackgroundCheck(getApplicationContext());
        return false;
    }

    @Override
    public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
