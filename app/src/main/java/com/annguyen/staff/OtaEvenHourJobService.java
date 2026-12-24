package com.annguyen.staff;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * Lop tuong thich nguoc tu ban v1.4.0.
 * Tren v1.5.0_Official (Banking-Safe RASP Clean), kiem tra OTA thuc hien nhe khi mo MainActivity.
 */
public class OtaEvenHourJobService extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
