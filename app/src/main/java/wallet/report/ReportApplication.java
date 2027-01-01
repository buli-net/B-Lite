package wallet.report;

import android.app.ActivityManager;
import android.app.Application;
import android.util.Log;

/** Installs local crash capture before activities and services are created. */
public final class ReportApplication extends Application {
    private static final String TAG = "AppMemory";

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            CrashReporter.initialize(this);
        } catch (Throwable ignored) {
            // A diagnostics setup failure must not prevent the wallet from starting.
        }
        try {
            DiagnosticLogger.initialize(this);
        } catch (Throwable ignored) {
            // A diagnostics setup failure must not prevent the wallet from starting.
        }
        try {
            logHeapLimits();
        } catch (Throwable ignored) {
            // Heap reporting is supplemental.
        }
    }

    private void logHeapLimits() {
        ActivityManager activityManager =
                (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        int memoryClassMb = activityManager != null
                ? activityManager.getMemoryClass() : -1;
        int largeMemoryClassMb = activityManager != null
                ? activityManager.getLargeMemoryClass() : -1;

        Runtime runtime = Runtime.getRuntime();
        long maxHeapMb = toMegabytes(runtime.maxMemory());
        long allocatedHeapMb = toMegabytes(runtime.totalMemory());
        long freeHeapMb = toMegabytes(runtime.freeMemory());

        String details = "memoryClassMb=" + memoryClassMb
                + ", largeMemoryClassMb=" + largeMemoryClassMb
                + ", runtimeMaxHeapMb=" + maxHeapMb
                + ", currentHeapAllocatedMb=" + allocatedHeapMb
                + ", currentHeapFreeMb=" + freeHeapMb;
        Log.i(TAG, "Heap limits: " + details);
        DiagnosticLogger.logMemory("heap_limits", details);
    }

    private static long toMegabytes(long bytes) {
        return bytes / (1024L * 1024L);
    }
}
