package com.annguyen.staff;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Tu dong khoi phuc lich kiem tra OTA ngam moi 2 gio chan (00:00, 02:00, 04:00 ... 22:00)
 * ngay sau khi khoi dong lai dien thoai hoac sau khi cai de nang cap goi APK moi.
 */
public final class OtaBootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            OtaUpdateManager.scheduleNextEvenHourBackgroundCheck(context.getApplicationContext());
        }
    }
}
