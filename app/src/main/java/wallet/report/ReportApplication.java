package wallet.report;

import android.app.Application;

/** Installs local crash capture before activities and services are created. */
public final class ReportApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        CrashReporter.initialize(this);
    }
}
