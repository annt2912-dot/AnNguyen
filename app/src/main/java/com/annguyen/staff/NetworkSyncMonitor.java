package com.annguyen.staff;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bo giam sat ket noi mang (su dung ACCESS_NETWORK_STATE co san - an toan App Ngan hang):
 * Tu dong day hang doi thao tac ngoai tuyen (Outbox) va doi chieu ma bam thay doi (Delta Sync)
 * ngay khi dien thoai co song 4G / Wi-Fi tro lai.
 */
public final class NetworkSyncMonitor {

    public interface SyncEventListener {
        void onBackgroundDeltaSynced(boolean dataChanged, int flushedOutboxCount, String summaryMessage);
    }

    private static final ExecutorService SYNC_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private static final AtomicBoolean SYNC_IN_FLIGHT = new AtomicBoolean(false);

    private static volatile SyncEventListener sActiveListener;

    private NetworkSyncMonitor() {}

    public static boolean isOnlineNow(Context ctx) {
        if (ctx == null) {
            return false;
        }
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return false;
        }
        Network active = cm.getActiveNetwork();
        if (active == null) {
            return false;
        }
        NetworkCapabilities caps = cm.getNetworkCapabilities(active);
        return caps != null
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    public static void setActiveListener(SyncEventListener listener) {
        sActiveListener = listener;
    }

    public static void ensureRegistered(final Context ctx) {
        if (ctx == null || REGISTERED.get()) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        ConnectivityManager cm = (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return;
        }
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        NetworkRequest req = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();
        try {
            cm.registerNetworkCallback(req, new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    triggerBackgroundDeltaSync(appCtx, false);
                }
            });
        } catch (RuntimeException ignored) {
            REGISTERED.set(false);
        }
    }

    public static void triggerBackgroundDeltaSync(final Context ctx, final boolean forceCheckNow) {
        if (ctx == null) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        if (!isOnlineNow(appCtx) || !SYNC_IN_FLIGHT.compareAndSet(false, true)) {
            return;
        }
        SYNC_EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    SecureSessionStore.StaffSession sess = SecureSessionStore.loadSession(appCtx);
                    if (sess == null || sess.offlineDemoMode) {
                        return;
                    }
                    boolean isEn = StaffConfig.isEnglish(appCtx);
                    final RelayApiClient.DeltaSyncReport report =
                            RelayApiClient.runSmartOutboxAndDeltaSync(appCtx, sess, forceCheckNow, isEn);

                    if (report.dataChanged || report.flushedOutboxCount > 0) {
                        MAIN_HANDLER.post(new Runnable() {
                            @Override
                            public void run() {
                                SyncEventListener listener = sActiveListener;
                                if (listener != null) {
                                    listener.onBackgroundDeltaSynced(
                                            report.dataChanged,
                                            report.flushedOutboxCount,
                                            report.summaryMessage
                                    );
                                }
                            }
                        });
                    }
                } finally {
                    SYNC_IN_FLIGHT.set(false);
                }
            }
        });
    }
}
