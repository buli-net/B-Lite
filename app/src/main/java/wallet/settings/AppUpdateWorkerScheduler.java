package wallet.settings;

import android.content.Context;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.concurrent.TimeUnit;

/** Schedules a battery-aware periodic check for application updates. */
final class AppUpdateWorkerScheduler {
    private static final String UNIQUE_WORK_NAME = "periodic_app_update_check";

    private AppUpdateWorkerScheduler() { }

    /** Ensures a schedule exists without resetting an already-running schedule. */
    static void schedule(Context context) {
        enqueue(context, ExistingPeriodicWorkPolicy.KEEP);
    }

    /** Replaces the existing schedule so a newly selected interval takes effect. */
    static void reschedule(Context context) {
        enqueue(context, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE);
    }

    private static void enqueue(Context context, ExistingPeriodicWorkPolicy policy) {
        Context appContext = context.getApplicationContext();
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        int intervalMinutes = AppUpdateChecker.getAutomaticCheckIntervalMinutes(appContext);
        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
                AppUpdateWorker.class,
                intervalMinutes,
                TimeUnit.MINUTES)
                .setConstraints(constraints)
                .addTag(UNIQUE_WORK_NAME)
                .build();

        WorkManager.getInstance(appContext)
                .enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, policy, request);
    }

    static void cancel(Context context) {
        WorkManager.getInstance(context.getApplicationContext())
                .cancelUniqueWork(UNIQUE_WORK_NAME);
    }
}
