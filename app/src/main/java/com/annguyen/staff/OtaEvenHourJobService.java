package com.annguyen.staff;

import android.app.job.JobParameters;
import android.app.job.JobService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dich vu He dieu hanh chay ngam moi 2 gio dung moc Gio Chan (00:00, 02:00 ... 22:00):
 * - Day not hang doi thao tac ngoai tuyen (Outbox) va doi chieu Delta Hash lam tuoi kho cuc bo.
 * - Kiem tra OTA ngam va day Thong bao he thong neu co ban phat hanh ANMAPK1 moi.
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
                        SecureSessionStore.StaffSession sess =
                                SecureSessionStore.loadSession(getApplicationContext());
                        if (sess != null && !sess.offlineDemoMode) {
                            RelayApiClient.runSmartOutboxAndDeltaSync(
                                    getApplicationContext(),
                                    sess,
                                    false,
                                    StaffConfig.isEnglish(getApplicationContext())
                            );
                        }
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
