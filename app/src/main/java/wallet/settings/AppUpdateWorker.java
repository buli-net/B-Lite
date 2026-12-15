package wallet.settings;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/** Performs the periodic release check and posts one notification per new version. */
public final class AppUpdateWorker extends Worker {

    public AppUpdateWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        if (!AppUpdateChecker.isAutomaticCheckEnabled(context)) {
            AppUpdateNotifications.cancel(context);
            return Result.success();
        }

        AppUpdateChecker.Result update = AppUpdateChecker.performCheck(context);
        if (update == null || !update.successful) {
            return Result.retry();
        }

        if (!update.updateAvailable) {
            AppUpdateNotifications.cancel(context);
            return Result.success();
        }

        AppUpdateChecker.notifyIfNewVersion(context, update);
        return Result.success();
    }
}
