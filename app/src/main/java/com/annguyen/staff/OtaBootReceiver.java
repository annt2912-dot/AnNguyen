package com.annguyen.staff;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Lop tuong thich nguoc tu ban v1.3.0 / v1.4.0.
 * Tren v1.5.0 (Banking-Safe RASP Clean), ung dung kiem tra OTA nhe khi mo app trong MainActivity
 * de khong can dang ky BroadcastReceiver chay nen.
 */
public class OtaBootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        // Khong chay nen de giu chuan Banking-Safe RASP Clean.
    }
}
