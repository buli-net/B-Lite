package wallet.report;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Debug;
import android.os.Process;
import android.os.SystemClock;
import android.os.StatFs;

import org.bitcoinj.base.BitcoinNetwork;
import org.bitcoinj.wallet.Wallet;

import wallet.main.MainActivityPresenter;
import wallet.network.NetworkConfig;
import wallet.watchonly.AccountXpubStore;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import wallet.main.R;

/** Bounded local diagnostics for application, sync, memory and process exits. */
public final class DiagnosticLogger {
    private static final String PREFS = "diagnostic_state";
    private static final String KEY_LAST_EXIT_TIMESTAMP = "last_exit_timestamp";
    private static final String KEY_PENDING_INCIDENT = "pending_incident";
    private static final long MAX_LOG_BYTES = 512L * 1024L;
    private static final long MAX_TRACE_BYTES = 512L * 1024L;
    private static final long MAX_ARCHIVE_BYTES = 9L * 1024L * 1024L;
    private static final long MEMORY_SAMPLE_INTERVAL_MINUTES = 1L;
    private static final int MAX_EXIT_RECORDS = 10;
    private static final int MAX_QUEUED_EVENTS = 128;
    private static final Object FILE_LOCK = new Object();

    private static volatile Context appContext;
    private static volatile File logDirectory;
    private static volatile ThreadPoolExecutor writer;
    private static volatile ScheduledExecutorService monitor;
    private static final AtomicInteger startedActivities = new AtomicInteger();
    private static volatile boolean foreground;
    private static volatile boolean memoryPressureActive;
    private static volatile long lastProcessStateSummaryAtElapsed;

    private DiagnosticLogger() {
    }

    public static synchronized void initialize(Application application) {
        if (appContext != null) {
            return;
        }
        appContext = application.getApplicationContext();
        logDirectory = new File(appContext.getFilesDir(), "logs");
        if (!logDirectory.exists()) {
            // Directory creation failure is handled by individual writes.
            logDirectory.mkdirs();
        }

        writer = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(MAX_QUEUED_EVENTS), runnable -> {
                    Thread thread = new Thread(runnable, "diagnostic-writer");
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.DiscardOldestPolicy());
        writer.allowCoreThreadTimeOut(true);

        registerLifecycleCallbacks(application);
        registerMemoryCallbacks(application);
        logApp("process_started", "pid=" + Process.myPid()
                + ", elapsedRealtimeMs=" + SystemClock.elapsedRealtime());
        logApp("device_snapshot", deviceSnapshot());
        logMemorySnapshot("startup");
        updateProcessStateSummary("stage=app_start;foreground=0", true);
        collectHistoricalExits(application.getApplicationContext());
        startMemoryMonitor();
    }

    public static void logApp(String event, String details) {
        enqueue("app.log", event, details);
    }

    public static void logSync(String event, String details) {
        enqueue("sync.log", event, details);
    }

    public static void logMemory(String event, String details) {
        enqueue("memory.log", event, details);
    }

    public static void recordNonFatal(String component, String operation, Throwable error) {
        ThreadPoolExecutor executor = writer;
        if (executor == null || error == null) {
            return;
        }
        executor.execute(() -> {
            appendThrowable("app.log", "non_fatal_error", component, operation, error);
        });
    }

    public static void logSyncSnapshot(String network, boolean syncing, int percent,
                                       int currentBlock, int targetBlock, int connectedPeers,
                                       int pendingPeers, long pingMillis, boolean networkAvailable) {
        String details = "network=" + safeToken(network)
                + ", syncing=" + syncing
                + ", progressPercent=" + percent
                + ", currentBlock=" + currentBlock
                + ", targetBlock=" + targetBlock
                + ", connectedPeers=" + connectedPeers
                + ", pendingPeers=" + pendingPeers
                + ", pingMs=" + pingMillis
                + ", networkAvailable=" + networkAvailable;
        logSync("periodic_snapshot", details);
        String processState = "foreground=" + (foreground ? 1 : 0)
                + ";network=" + safeToken(network)
                + ";syncing=" + (syncing ? 1 : 0)
                + ";progress=" + Math.max(0, Math.min(100, percent))
                + ";block=" + Math.max(0, currentBlock)
                + ";target=" + Math.max(0, targetBlock)
                + ";peers=" + Math.max(0, connectedPeers)
                + ";net=" + (networkAvailable ? 1 : 0);
        updateProcessStateSummary(processState, false);
    }

    private static void updateProcessStateSummary(String state, boolean force) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || state == null) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long minimumInterval = force ? 60L * 1000L : 5L * 60L * 1000L;
        long lastUpdate = lastProcessStateSummaryAtElapsed;
        if (lastUpdate > 0L && now - lastUpdate < minimumInterval) {
            return;
        }
        try {
            Context context = appContext;
            if (context == null) {
                return;
            }
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) {
                return;
            }
            byte[] bytes = state.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 128) {
                bytes = java.util.Arrays.copyOf(bytes, 128);
            }
            manager.setProcessStateSummary(bytes);
            lastProcessStateSummaryAtElapsed = now;
        } catch (Throwable ignored) {
            // Process state summaries are supplemental and must never affect wallet operation.
        }
    }

    public static void logMemorySnapshot(String reason) {
        ThreadPoolExecutor executor = writer;
        if (executor == null) {
            writeMemorySnapshotSynchronously(reason);
            return;
        }
        executor.execute(() -> writeMemorySnapshotSynchronously(reason));
    }

    public static boolean hasPendingIncident(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_PENDING_INCIDENT, false);
    }

    public static void clearPendingIncident(Context context) {
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PENDING_INCIDENT, false).apply();
    }

    /** Writes a minimal crash record synchronously so it can survive fatal errors. */
    static void recordFatalCrash(Thread thread, Throwable error) {
        File directory = resolveLogDirectory();
        if (directory == null) {
            return;
        }
        File file = new File(directory, "crash.log");
        try {
            synchronized (FILE_LOCK) {
                if (!directory.exists() && !directory.mkdirs()) {
                    return;
                }
                rotateIfNeeded(file, MAX_LOG_BYTES);
                try (PrintWriter output = new PrintWriter(new OutputStreamWriter(
                        new FileOutputStream(file, true), StandardCharsets.UTF_8))) {
                    output.println(System.currentTimeMillis() + " fatal_crash pid=" + Process.myPid()
                            + " thread=" + (thread == null ? "unknown" : safeToken(thread.getName())));
                    Runtime runtime = Runtime.getRuntime();
                    output.println("foreground=" + foreground
                            + ", javaHeapUsedBytes=" + (runtime.totalMemory() - runtime.freeMemory())
                            + ", javaHeapAllocatedBytes=" + runtime.totalMemory()
                            + ", javaHeapMaxBytes=" + runtime.maxMemory()
                            + ", nativeHeapAllocatedBytes=" + Debug.getNativeHeapAllocatedSize());
                    if (error != null) {
                        error.printStackTrace(output);
                    } else {
                        output.println("exception=unknown");
                    }
                    output.println();
                }
            }
        } catch (Throwable ignored) {
            // Never replace the original fatal exception with a diagnostics failure.
        }
    }

    /** Creates a bounded archive containing the local logs and a fresh system snapshot. */
    public static void createDiagnosticArchive(Context context, File destination) throws IOException {
        Context app = context.getApplicationContext();
        logApp("diagnostic_archive_requested", "source=local_logs");
        logMemorySnapshot("report_export");
        flushPendingWrites(2000L);
        File parent = destination.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Could not create diagnostics output directory");
        }

        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(
                new FileOutputStream(destination, false)))) {
            long[] totalBytes = {0L};
            synchronized (FILE_LOCK) {
                File directory = resolveLogDirectory();
                if (directory != null) {
                    File[] files = directory.listFiles();
                    if (files != null) {
                        java.util.Arrays.sort(files,
                                (left, right) -> Integer.compare(
                                        archivePriority(left.getName()), archivePriority(right.getName())));
                        for (File file : files) {
                            if (file.isFile()) {
                                addFileToArchive(zip, file, totalBytes);
                            }
                        }
                    }
                }
            }
            addTextToArchive(zip, "diagnostic-summary.txt", buildSummary(app), totalBytes);
        } catch (IOException error) {
            destination.delete();
            throw error;
        }
    }

    private static int archivePriority(String name) {
        if (name.equals("crash.log") || name.equals("crash.log.1")) return 0;
        if (name.startsWith("native-tombstone-")) return 1;
        if (name.startsWith("anr-trace-")) return 2;
        if (name.equals("exit-history.log") || name.equals("exit-history.log.1")) return 3;
        if (name.equals("memory.log") || name.equals("memory.log.1")) return 4;
        if (name.equals("sync.log") || name.equals("sync.log.1")) return 5;
        if (name.equals("app.log") || name.equals("app.log.1")) return 6;
        return 7;
    }

    private static void addFileToArchive(ZipOutputStream zip, File file, long[] totalBytes)
            throws IOException {
        if (totalBytes[0] >= MAX_ARCHIVE_BYTES || file.length() <= 0L) {
            return;
        }
        zip.putNextEntry(new ZipEntry(file.getName()));
        long remaining = MAX_ARCHIVE_BYTES - totalBytes[0];
        try (InputStream input = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[8192];
            int read;
            while (remaining > 0L && (read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining))) != -1) {
                zip.write(buffer, 0, read);
                remaining -= read;
                totalBytes[0] += read;
            }
        }
        zip.closeEntry();
    }

    private static void addTextToArchive(ZipOutputStream zip, String name, String text,
                                         long[] totalBytes) throws IOException {
        if (totalBytes[0] >= MAX_ARCHIVE_BYTES) {
            return;
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        int length = (int) Math.min(bytes.length, MAX_ARCHIVE_BYTES - totalBytes[0]);
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes, 0, length);
        zip.closeEntry();
        totalBytes[0] += length;
    }


    private static void flushPendingWrites(long timeoutMillis) {
        ThreadPoolExecutor executor = writer;
        if (executor == null) {
            return;
        }
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        try {
            executor.execute(latch::countDown);
            latch.await(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException ignored) {
            // Continue with the files already persisted.
        }
    }

    private static void enqueue(String fileName, String event, String details) {
        ThreadPoolExecutor executor = writer;
        if (executor == null) {
            appendLineSynchronously(fileName, event, details);
            return;
        }
        executor.execute(() -> appendLineSynchronously(fileName, event, details));
    }

    private static void appendLineSynchronously(String fileName, String event, String details) {
        File directory = resolveLogDirectory();
        if (directory == null) {
            return;
        }
        try {
            synchronized (FILE_LOCK) {
                if (!directory.exists() && !directory.mkdirs()) {
                    return;
                }
                File file = new File(directory, fileName);
                rotateIfNeeded(file, MAX_LOG_BYTES);
                try (BufferedWriter output = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(file, true), StandardCharsets.UTF_8))) {
                    output.write(timestamp());
                    output.write(' ');
                    output.write(safeToken(event));
                    if (details != null && !details.isEmpty()) {
                        output.write(' ');
                        output.write(safeLine(details, 1200));
                    }
                    output.newLine();
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // Diagnostics are best-effort and must not affect wallet or sync operation.
        }
    }

    private static void appendThrowable(String fileName, String event, String component,
                                        String operation, Throwable error) {
        File directory = resolveLogDirectory();
        if (directory == null) {
            return;
        }
        try {
            synchronized (FILE_LOCK) {
                if (!directory.exists() && !directory.mkdirs()) {
                    return;
                }
                File file = new File(directory, fileName);
                rotateIfNeeded(file, MAX_LOG_BYTES);
                try (PrintWriter output = new PrintWriter(new OutputStreamWriter(
                        new FileOutputStream(file, true), StandardCharsets.UTF_8))) {
                    output.println(timestamp() + " " + event
                            + " component=" + safeToken(component)
                            + " operation=" + safeToken(operation));
                    error.printStackTrace(output);
                    output.println();
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // Diagnostics are best-effort.
        }
    }

    private static void rotateIfNeeded(File file, long limit) {
        if (!file.exists() || file.length() < limit) {
            return;
        }
        File previous = new File(file.getParentFile(), file.getName() + ".1");
        if (previous.exists()) {
            previous.delete();
        }
        file.renameTo(previous);
    }

    private static File resolveLogDirectory() {
        File directory = logDirectory;
        Context context = appContext;
        if (directory == null && context != null) {
            directory = new File(context.getFilesDir(), "logs");
            logDirectory = directory;
        }
        return directory;
    }

    private static void registerLifecycleCallbacks(Application application) {
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity, android.os.Bundle state) {
                logApp("activity_created", "activity=" + activity.getClass().getSimpleName());
            }

            @Override public void onActivityStarted(Activity activity) {
                if (startedActivities.incrementAndGet() == 1) {
                    foreground = true;
                    logApp("application_foreground", "activity=" + activity.getClass().getSimpleName());
                    updateProcessStateSummary("stage=foreground;foreground=1", true);
                }
            }

            @Override public void onActivityResumed(Activity activity) {
                logApp("activity_resumed", "activity=" + activity.getClass().getSimpleName());
            }

            @Override public void onActivityPaused(Activity activity) {
                logApp("activity_paused", "activity=" + activity.getClass().getSimpleName());
            }

            @Override public void onActivityStopped(Activity activity) {
                int remaining = Math.max(0, startedActivities.decrementAndGet());
                startedActivities.set(remaining);
                if (remaining == 0) {
                    foreground = false;
                    logApp("application_background", "activity=" + activity.getClass().getSimpleName());
                    updateProcessStateSummary("stage=background;foreground=0", true);
                }
            }

            @Override public void onActivitySaveInstanceState(Activity activity, android.os.Bundle state) { }
            @Override public void onActivityDestroyed(Activity activity) {
                logApp("activity_destroyed", "activity=" + activity.getClass().getSimpleName());
            }
        });
    }

    private static void registerMemoryCallbacks(Application application) {
        application.registerComponentCallbacks(new ComponentCallbacks2() {
            @Override public void onTrimMemory(int level) {
                logMemory("trim_memory", "level=" + level + ", foreground=" + foreground);
                logMemorySnapshot("trim_memory_" + level);
            }

            @Override public void onLowMemory() {
                logMemory("low_memory_callback", "foreground=" + foreground);
                logMemorySnapshot("low_memory_callback");
            }

            @Override public void onConfigurationChanged(android.content.res.Configuration config) { }
        });
    }

    private static synchronized void startMemoryMonitor() {
        if (monitor != null) {
            return;
        }
        ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "diagnostic-monitor");
            thread.setDaemon(true);
            return thread;
        });
        executor.setRemoveOnCancelPolicy(true);
        monitor = executor;
        executor.scheduleWithFixedDelay(() -> writeMemorySnapshotSynchronously("periodic"),
                MEMORY_SAMPLE_INTERVAL_MINUTES, MEMORY_SAMPLE_INTERVAL_MINUTES, TimeUnit.MINUTES);
    }

    private static void writeMemorySnapshotSynchronously(String reason) {
        Context context = appContext;
        if (context == null) {
            return;
        }
        try {
            Runtime runtime = Runtime.getRuntime();
            ActivityManager.MemoryInfo systemMemory = new ActivityManager.MemoryInfo();
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager != null) {
                manager.getMemoryInfo(systemMemory);
            }
            Debug.MemoryInfo processMemory = new Debug.MemoryInfo();
            Debug.getMemoryInfo(processMemory);
            ActivityManager.RunningAppProcessInfo processInfo =
                    new ActivityManager.RunningAppProcessInfo();
            ActivityManager.getMyMemoryState(processInfo);

            long javaHeapUsed = runtime.totalMemory() - runtime.freeMemory();
            long javaHeapMax = runtime.maxMemory();
            String details = "reason=" + safeToken(reason)
                    + ", foreground=" + foreground
                    + ", javaHeapUsedBytes=" + javaHeapUsed
                    + ", javaHeapAllocatedBytes=" + runtime.totalMemory()
                    + ", javaHeapMaxBytes=" + javaHeapMax
                    + ", nativeHeapAllocatedBytes=" + Debug.getNativeHeapAllocatedSize()
                    + ", nativeHeapSizeBytes=" + Debug.getNativeHeapSize()
                    + ", nativeHeapFreeBytes=" + Debug.getNativeHeapFreeSize()
                    + ", pssKb=" + processMemory.getTotalPss()
                    + ", privateDirtyKb=" + processMemory.getTotalPrivateDirty()
                    + ", systemTotalMemBytes=" + systemMemory.totalMem
                    + ", systemAvailableMemBytes=" + systemMemory.availMem
                    + ", systemLowMemory=" + systemMemory.lowMemory
                    + ", systemThresholdBytes=" + systemMemory.threshold
                    + ", processImportance=" + processInfo.importance
                    + ", storageAvailableBytes=" + getAvailableStorageBytes(context)
                    + ", storageTotalBytes=" + getTotalStorageBytes(context);
            appendLineSynchronously("memory.log", "memory_snapshot", details);
            boolean memoryPressure = (javaHeapMax > 0L && javaHeapUsed >= javaHeapMax * 0.85d)
                    || systemMemory.lowMemory
                    || (systemMemory.threshold > 0L
                    && systemMemory.availMem <= systemMemory.threshold);
            if (memoryPressure && !memoryPressureActive) {
                memoryPressureActive = true;
                appendLineSynchronously("memory.log", "memory_pressure_started", details);
            } else if (!memoryPressure && memoryPressureActive) {
                memoryPressureActive = false;
                appendLineSynchronously("memory.log", "memory_pressure_cleared", details);
            }
        } catch (Throwable ignored) {
            // Memory sampling must never affect the application.
        }
    }

    private static void collectHistoricalExits(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Api30ExitInfo.collect(context);
        }
    }

    private static long getAvailableStorageBytes(Context context) {
        try {
            StatFs stats = new StatFs(context.getFilesDir().getAbsolutePath());
            return stats.getAvailableBytes();
        } catch (RuntimeException ignored) {
            return -1L;
        }
    }

    private static long getTotalStorageBytes(Context context) {
        try {
            StatFs stats = new StatFs(context.getFilesDir().getAbsolutePath());
            return stats.getTotalBytes();
        } catch (RuntimeException ignored) {
            return -1L;
        }
    }

    private static String buildSummary(Context context) {
        StringBuilder result = new StringBuilder(1024);
        result.append(context.getString(R.string.diagnostic_summary_generated, timestamp())).append('\n');
        result.append(context.getString(R.string.diagnostic_summary_pid, Process.myPid())).append('\n');
        result.append(context.getString(R.string.diagnostic_summary_foreground,
                String.valueOf(foreground))).append('\n');
        result.append(context.getString(R.string.diagnostic_summary_elapsed_realtime,
                SystemClock.elapsedRealtime())).append('\n');
        result.append(deviceSnapshot()).append('\n');
        Runtime runtime = Runtime.getRuntime();
        result.append(context.getString(R.string.diagnostic_summary_java_heap_used,
                runtime.totalMemory() - runtime.freeMemory())).append('\n');
        result.append(context.getString(R.string.diagnostic_summary_java_heap_allocated,
                runtime.totalMemory())).append('\n');
        result.append(context.getString(R.string.diagnostic_summary_java_heap_max,
                runtime.maxMemory())).append('\n');
        result.append(context.getString(R.string.diagnostic_summary_native_heap_allocated,
                Debug.getNativeHeapAllocatedSize())).append('\n');
        result.append(context.getString(R.string.diagnostic_summary_native_heap_size,
                Debug.getNativeHeapSize())).append('\n');
        result.append(context.getString(R.string.diagnostic_summary_storage_available,
                getAvailableStorageBytes(context))).append('\n');
        result.append(context.getString(R.string.diagnostic_summary_storage_total,
                getTotalStorageBytes(context))).append('\n');
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (manager != null) {
            manager.getMemoryInfo(info);
            result.append(context.getString(R.string.diagnostic_summary_system_total_memory,
                    info.totalMem)).append('\n');
            result.append(context.getString(R.string.diagnostic_summary_system_available_memory,
                    info.availMem)).append('\n');
            result.append(context.getString(R.string.diagnostic_summary_system_low_memory,
                    String.valueOf(info.lowMemory))).append('\n');
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && manager != null) {
            Api30ExitInfo.appendRecentExitSummary(result, manager, context);
            result.append(context.getString(R.string.diagnostic_summary_low_memory_kill_supported,
                    String.valueOf(ActivityManager.isLowMemoryKillReportSupported()))).append('\n');
        }
        appendWalletSummary(result, context);
        return result.toString();
    }

    private static void appendWalletSummary(StringBuilder result, Context context) {
        try {
            Wallet wallet = MainActivityPresenter.getActiveWallet();
            result.append(context.getString(R.string.diagnostic_summary_wallet_loaded,
                    String.valueOf(wallet != null))).append('\n');
            if (wallet == null) {
                return;
            }
            BitcoinNetwork network = NetworkConfig.get(context);
            result.append(context.getString(R.string.diagnostic_summary_wallet_last_seen_block,
                    wallet.getLastBlockSeenHeight())).append('\n');
            int transactionCount = wallet.getTransactions(true).size();
            result.append(context.getString(R.string.diagnostic_summary_wallet_transaction_count,
                    transactionCount)).append('\n');
            result.append(context.getString(R.string.diagnostic_summary_wallet_key_chain_count,
                    wallet.getActiveKeyChains().size())).append('\n');
            result.append(context.getString(R.string.diagnostic_summary_watch_only_account_count,
                    AccountXpubStore.getAccountCount(context, network))).append('\n');
            result.append(context.getString(R.string.diagnostic_summary_watch_only_address_count,
                    AccountXpubStore.getConfiguredAddressCount(context, network))).append('\n');
        } catch (Throwable ignored) {
            result.append(context.getString(R.string.diagnostic_summary_wallet_unavailable)).append('\n');
        }
    }

    private static String deviceSnapshot() {
        Context context = appContext;
        String versionName = "unknown";
        long versionCode = -1L;
        if (context != null) {
            try {
                PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                versionName = info.versionName == null ? "unknown" : info.versionName;
                versionCode = info.getLongVersionCode();
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        StringBuilder abis = new StringBuilder();
        for (String abi : Build.SUPPORTED_ABIS) {
            if (abis.length() > 0) {
                abis.append(',');
            }
            abis.append(safeToken(abi));
        }
        return "version=" + safeToken(versionName)
                + ", versionCode=" + versionCode
                + ", androidRelease=" + safeToken(Build.VERSION.RELEASE)
                + ", api=" + Build.VERSION.SDK_INT
                + ", manufacturer=" + safeToken(Build.MANUFACTURER)
                + ", model=" + safeToken(Build.MODEL)
                + ", abis=" + abis;
    }

    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.R)
    private static final class Api30ExitInfo {
        private Api30ExitInfo() {
        }

        static void collect(Context context) {
            try {
                ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
                if (manager == null) {
                    return;
                }
                List<ApplicationExitInfo> exits = manager.getHistoricalProcessExitReasons(
                        context.getPackageName(), 0, MAX_EXIT_RECORDS);
                if (exits == null || exits.isEmpty()) {
                    return;
                }

                long lastProcessed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .getLong(KEY_LAST_EXIT_TIMESTAMP, 0L);
                long newestTimestamp = lastProcessed;
                boolean incidentDetected = false;
                for (ApplicationExitInfo exit : exits) {
                    long timestamp = exit.getTimestamp();
                    if (timestamp <= lastProcessed) {
                        continue;
                    }
                    newestTimestamp = Math.max(newestTimestamp, timestamp);
                    incidentDetected |= isIncidentReason(exit);
                    appendExitRecord(exit);
                    ThreadPoolExecutor executor = writer;
                    if (executor != null) {
                        // A trace can contain an earlier ANR even if the process later exited
                        // for a different reason, so ask Android for traces on each new record.
                        executor.execute(() -> saveExitTrace(exit));
                    }
                }
                if (newestTimestamp > lastProcessed) {
                    final long timestampToPersist = newestTimestamp;
                    Runnable persistExitTimestamp = () -> context.getSharedPreferences(
                                    PREFS, Context.MODE_PRIVATE).edit()
                            .putLong(KEY_LAST_EXIT_TIMESTAMP, timestampToPersist).apply();
                    ThreadPoolExecutor executor = writer;
                    if (executor != null) {
                        // Persist the marker after queued trace copies. If the process dies
                        // before traces finish, the records can be collected again next time.
                        executor.execute(persistExitTimestamp);
                    } else {
                        persistExitTimestamp.run();
                    }
                }
                if (incidentDetected) {
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putBoolean(KEY_PENDING_INCIDENT, true).apply();
                    CrashReporter.markIncidentDetected(context);
                }
            } catch (Throwable error) {
                appendThrowable("exit-history.log", "exit_history_read_failed",
                        "process_monitor", "collect_historical_exits", error);
            }
        }

        static void appendRecentExitSummary(StringBuilder result, ActivityManager manager,
                                            Context context) {
            try {
                List<ApplicationExitInfo> exits = manager.getHistoricalProcessExitReasons(
                        context.getPackageName(), 0, 3);
                if (exits != null && !exits.isEmpty()) {
                    result.append(context.getString(R.string.diagnostic_summary_latest_exits))
                            .append(':').append('\n');
                    for (ApplicationExitInfo exit : exits) {
                        result.append("- timestamp=").append(exit.getTimestamp())
                                .append(", reason=").append(exitReasonName(exit))
                                .append(", pssKb=").append(exit.getPss())
                                .append(", rssKb=").append(exit.getRss()).append('\n');
                    }
                }
            } catch (RuntimeException ignored) {
                result.append(context.getString(
                        R.string.diagnostic_summary_exit_history_unavailable)).append('\n');
            }
        }

        private static boolean isIncidentReason(ApplicationExitInfo exit) {
            int reason = exit.getReason();
            if (reason == ApplicationExitInfo.REASON_CRASH
                    || reason == ApplicationExitInfo.REASON_CRASH_NATIVE
                    || reason == ApplicationExitInfo.REASON_ANR
                    || reason == ApplicationExitInfo.REASON_LOW_MEMORY
                    || reason == ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE
                    || reason == ApplicationExitInfo.REASON_DEPENDENCY_DIED
                    || reason == ApplicationExitInfo.REASON_INITIALIZATION_FAILURE
                    || reason == 14  // App Freezer, introduced after API 30.
                    || reason == ApplicationExitInfo.REASON_SIGNALED
                    || reason == 17  // Android memory-limiter exit reason.
                    || reason == 18) { // Android resource-anomaly exit reason.
                return true;
            }
            // Android 17.0/17.1 report some memory-limiter kills as OTHER.
            String description = exit.getDescription();
            return reason == ApplicationExitInfo.REASON_OTHER
                    && description != null
                    && description.toLowerCase(Locale.US).contains("memorylimiter:anonswap");
        }

        private static String signalName(int reason, int status) {
            if (reason != ApplicationExitInfo.REASON_SIGNALED) {
                return "not_applicable";
            }
            switch (status) {
                case 2: return "SIGINT";
                case 4: return "SIGILL";
                case 5: return "SIGTRAP";
                case 6: return "SIGABRT";
                case 7: return "SIGBUS";
                case 8: return "SIGFPE";
                case 9: return "SIGKILL";
                case 11: return "SIGSEGV";
                case 15: return "SIGTERM";
                default: return "signal_" + status;
            }
        }

        private static void appendExitRecord(ApplicationExitInfo exit) {
            byte[] processState = exit.getProcessStateSummary();
            String processStateText = processState == null ? "unavailable"
                    : safeLine(new String(processState, StandardCharsets.UTF_8), 128);
            String details = "timestamp=" + exit.getTimestamp()
                    + ", pid=" + exit.getPid()
                    + ", reason=" + exitReasonName(exit)
                    + ", reasonCode=" + exit.getReason()
                    + ", signal=" + signalName(exit.getReason(), exit.getStatus())
                    + ", process=" + safeToken(exit.getProcessName())
                    + ", importance=" + exit.getImportance()
                    + ", status=" + exit.getStatus()
                    + ", pssKb=" + exit.getPss()
                    + ", rssKb=" + exit.getRss()
                    + ", processState=" + processStateText
                    + ", description=" + safeLine(exit.getDescription(), 600);
            if (Build.VERSION.SDK_INT >= 37 && exit.getReason() == ApplicationExitInfo.REASON_ANR) {
                try {
                    ApplicationExitInfo.AnrInfo anrInfo = exit.getAnrInfo();
                    if (anrInfo != null) {
                        details += ", anrId=" + anrInfo.getAnrId()
                                + ", anrType=" + anrInfo.getAnrType()
                                + ", anrTimeoutMs=" + anrInfo.getTimeoutMillis()
                                + ", anrUserPerceptible=" + anrInfo.isUserPerceptible();
                    }
                } catch (Throwable ignored) {
                    // Structured ANR metadata is optional on supported platform builds.
                }
            }
            appendLineSynchronously("exit-history.log", "process_exit", details);
        }

        private static void saveExitTrace(ApplicationExitInfo exit) {
            InputStream input = null;
            try {
                input = exit.getTraceInputStream();
                if (input == null) {
                    return;
                }
                File directory = resolveLogDirectory();
                if (directory == null || (!directory.exists() && !directory.mkdirs())) {
                    return;
                }
                boolean anr = exit.getReason() == ApplicationExitInfo.REASON_ANR;
                boolean nativeCrash = exit.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE
                        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
                String prefix = anr ? "anr-trace-"
                        : nativeCrash ? "native-tombstone-" : "exit-trace-";
                String extension = nativeCrash ? ".pb" : ".txt";
                File file = new File(directory, prefix + exit.getTimestamp() + extension);
                synchronized (FILE_LOCK) {
                    try (InputStream source = new BufferedInputStream(input);
                         OutputStream output = new BufferedOutputStream(new FileOutputStream(file, false))) {
                        byte[] buffer = new byte[8192];
                        long total = 0L;
                        int read;
                        while (total < MAX_TRACE_BYTES
                                && (read = source.read(buffer, 0,
                                (int) Math.min(buffer.length, MAX_TRACE_BYTES - total))) != -1) {
                            output.write(buffer, 0, read);
                            total += read;
                        }
                    }
                    input = null;
                    pruneTraceFiles(directory, prefix, 2);
                }
            } catch (Throwable error) {
                appendThrowable("exit-history.log", "exit_trace_read_failed",
                        "process_monitor", "read_exit_trace", error);
            } finally {
                if (input != null) {
                    try {
                        input.close();
                    } catch (IOException ignored) {
                    }
                }
            }
        }

        private static void pruneTraceFiles(File directory, String prefix, int keep) {
            File[] files = directory.listFiles((dir, name) -> name.startsWith(prefix));
            if (files == null || files.length <= keep) {
                return;
            }
            java.util.Arrays.sort(files,
                    (left, right) -> Long.compare(right.lastModified(), left.lastModified()));
            for (int i = keep; i < files.length; i++) {
                files[i].delete();
            }
        }

        private static String exitReasonName(ApplicationExitInfo exit) {
            int reason = exit.getReason();
            if (reason == ApplicationExitInfo.REASON_OTHER) {
                String description = exit.getDescription();
                if (description != null
                        && description.toLowerCase(Locale.US).contains("memorylimiter:anonswap")) {
                    return "MEMORY_LIMITER";
                }
            }
            return exitReasonName(reason);
        }

        private static String exitReasonName(int reason) {
            switch (reason) {
                case ApplicationExitInfo.REASON_ANR: return "ANR";
                case ApplicationExitInfo.REASON_CRASH: return "CRASH";
                case ApplicationExitInfo.REASON_CRASH_NATIVE: return "CRASH_NATIVE";
                case ApplicationExitInfo.REASON_LOW_MEMORY: return "LOW_MEMORY";
                case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "EXCESSIVE_RESOURCE_USAGE";
                case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "DEPENDENCY_DIED";
                case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "INITIALIZATION_FAILURE";
                case ApplicationExitInfo.REASON_USER_REQUESTED: return "USER_REQUESTED";
                case ApplicationExitInfo.REASON_USER_STOPPED: return "USER_STOPPED";
                case ApplicationExitInfo.REASON_EXIT_SELF: return "EXIT_SELF";
                case ApplicationExitInfo.REASON_SIGNALED: return "SIGNALED";
                case 14: return "FREEZER"; // Added in API 33.
                case 15: return "PACKAGE_STATE_CHANGE"; // Added in API 34.
                case 16: return "PACKAGE_UPDATED"; // Added in API 34.
                case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "PERMISSION_CHANGE";
                case ApplicationExitInfo.REASON_OTHER: return "OTHER";
                case ApplicationExitInfo.REASON_UNKNOWN: return "UNKNOWN";
                case 17: return "MEMORY_LIMITER";
                case 18: return "ANOMALY";
                default: return "OTHER";
            }
        }
    }

    private static String timestamp() {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(new Date());
    }

    private static String safeToken(String value) {
        if (value == null || value.isEmpty()) {
            return "unknown";
        }
        return value.replaceAll("[^A-Za-z0-9._:-]", "_");
    }

    private static String safeLine(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String safe = value.replace('\n', ' ').replace('\r', ' ');
        return safe.length() > maxLength ? safe.substring(0, maxLength) : safe;
    }
}
