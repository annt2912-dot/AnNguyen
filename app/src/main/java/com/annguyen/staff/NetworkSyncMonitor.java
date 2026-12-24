package com.annguyen.staff;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;

/**
 * Lop tuong thich nguoc tu ban v1.4.0.
 * Kiem tra trang thai ket noi mang an toan chi dung ACCESS_NETWORK_STATE.
 */
public final class NetworkSyncMonitor {

    private NetworkSyncMonitor() {
    }

    public static boolean isOnline(Context ctx) {
        if (ctx == null) {
            return false;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            NetworkInfo info = cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
