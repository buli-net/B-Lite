package wallet.device;

import android.app.ActivityManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.StatFs;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.widget.Toolbar;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import wallet.main.R;
import wallet.ui.chart.TimeSeriesChartView;
import wallet.ui.BaseActivity;

/** Displays device information that is available to an ordinary, non-rooted app. */
public final class DeviceMonitorActivity extends BaseActivity {

    private static final long SAMPLE_INTERVAL_MILLIS = 1_000L;
    private static final int MAX_SAMPLES = 24 * 60 * 60;
    private static final int MAX_CHART_POINTS = 600;
    private static final long APP_STORAGE_SCAN_INTERVAL_MILLIS = 30_000L;
    private static final int[] RANGE_MINUTES = {1, 5, 15, 60, 360, 1440};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ArrayList<Sample> samples = new ArrayList<>();
    private final ExecutorService appStorageExecutor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean appStorageScanRunning = new AtomicBoolean(false);

    private TextView cpuUsage;
    private TextView appCpuUsage;
    private TextView cpuModel;
    private TextView cpuCores;
    private TextView memoryUsed;
    private TextView memoryAvailable;
    private TextView memoryTotal;
    private TextView appMemory;
    private TextView appJavaHeap;
    private TextView appNativeHeap;
    private TextView appNativeHeapSize;
    private TextView batteryLevel;
    private TextView batteryState;
    private TextView batteryTemperature;
    private TextView batteryVoltage;
    private TextView batteryCurrent;
    private TextView batteryAverageCurrent;
    private TextView batteryChargeCounter;
    private TextView batteryHealth;
    private TextView screenResolution;
    private TextView screenRefreshRate;
    private TextView screenDensity;
    private TextView screenBrightness;
    private TextView screenOrientation;
    private TextView storageUsed;
    private TextView storageAvailable;
    private TextView storageTotal;
    private TextView appStorageData;
    private TextView appStorageCache;
    private TextView appStorageApks;
    private TextView appStorageExternal;
    private TextView appStorageTotal;
    private TextView networkConnection;
    private TextView networkReceived;
    private TextView networkSent;
    private TextView thermalStatus;
    private TextView powerSaveMode;
    private TextView systemManufacturer;
    private TextView systemAndroidVersion;
    private TextView systemSecurityPatch;
    private TextView systemUptime;
    private TextView updatedAt;
    private Spinner chartTimeRange;
    private TimeSeriesChartView cpuChart;
    private TimeSeriesChartView memoryChart;
    private TimeSeriesChartView appMemoryChart;
    private TimeSeriesChartView javaHeapChart;
    private TimeSeriesChartView nativeHeapChart;
    private TimeSeriesChartView batteryChart;
    private TimeSeriesChartView batteryTemperatureChart;
    private TimeSeriesChartView screenChart;
    private TimeSeriesChartView storageChart;
    private TimeSeriesChartView appStorageChart;
    private TimeSeriesChartView networkChart;
    private TimeSeriesChartView thermalChart;

    private long previousCpuTotal = -1L;
    private long previousCpuIdle = -1L;
    private long previousAppCpuTime = -1L;
    private long previousElapsedTime = -1L;
    private int chartRangeIndex = 1;
    private long previousNetworkRxBytes = -1L;
    private long previousNetworkTxBytes = -1L;
    private long previousNetworkSampleElapsed = -1L;
    private long lastAppStorageScanElapsed = -1L;
    private volatile AppStorageInfo latestAppStorageInfo = new AppStorageInfo();
    private volatile boolean activityDestroyed;

    private final Runnable sampler = new Runnable() {
        @Override
        public void run() {
            PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
            if (powerManager != null && !powerManager.isInteractive()) {
                resetCpuBaselines();
                handler.postDelayed(this, SAMPLE_INTERVAL_MILLIS);
                return;
            }
            collectAndRender();
            handler.postDelayed(this, SAMPLE_INTERVAL_MILLIS);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_device_monitor);

        Toolbar toolbar = findViewById(R.id.toolbar_device_monitor);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.device_monitor_title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        bindViews();
        Object retained = getLastCustomNonConfigurationInstance();
        if (retained instanceof RetainedMonitorState) {
            samples = ((RetainedMonitorState) retained).samples;
        }
        chartRangeIndex = getSharedPreferences("device_monitor_preferences", MODE_PRIVATE)
                .getInt("time_range_index", 1);
        if (chartRangeIndex < 0 || chartRangeIndex >= RANGE_MINUTES.length) {
            chartRangeIndex = 1;
        }
        chartTimeRange.setSelection(chartRangeIndex);
        chartTimeRange.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent,
                                       android.view.View view, int position, long id) {
                if (position < 0 || position >= RANGE_MINUTES.length) return;
                chartRangeIndex = position;
                getSharedPreferences("device_monitor_preferences", MODE_PRIVATE).edit()
                        .putInt("time_range_index", position).apply();
                renderCharts();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        updateStaticDeviceInformation();
        renderCharts();
    }

    private void bindViews() {
        cpuUsage = findViewById(R.id.deviceMonitorCpuUsage);
        appCpuUsage = findViewById(R.id.deviceMonitorAppCpuUsage);
        cpuModel = findViewById(R.id.deviceMonitorCpuModel);
        cpuCores = findViewById(R.id.deviceMonitorCpuCores);
        memoryUsed = findViewById(R.id.deviceMonitorMemoryUsed);
        memoryAvailable = findViewById(R.id.deviceMonitorMemoryAvailable);
        memoryTotal = findViewById(R.id.deviceMonitorMemoryTotal);
        appMemory = findViewById(R.id.deviceMonitorAppMemory);
        appJavaHeap = findViewById(R.id.deviceMonitorAppJavaHeap);
        appNativeHeap = findViewById(R.id.deviceMonitorAppNativeHeap);
        appNativeHeapSize = findViewById(R.id.deviceMonitorAppNativeHeapSize);
        batteryLevel = findViewById(R.id.deviceMonitorBatteryLevel);
        batteryState = findViewById(R.id.deviceMonitorBatteryState);
        batteryTemperature = findViewById(R.id.deviceMonitorBatteryTemperature);
        batteryVoltage = findViewById(R.id.deviceMonitorBatteryVoltage);
        batteryCurrent = findViewById(R.id.deviceMonitorBatteryCurrent);
        batteryAverageCurrent = findViewById(R.id.deviceMonitorBatteryAverageCurrent);
        batteryChargeCounter = findViewById(R.id.deviceMonitorBatteryChargeCounter);
        batteryHealth = findViewById(R.id.deviceMonitorBatteryHealth);
        screenResolution = findViewById(R.id.deviceMonitorScreenResolution);
        screenRefreshRate = findViewById(R.id.deviceMonitorScreenRefreshRate);
        screenDensity = findViewById(R.id.deviceMonitorScreenDensity);
        screenBrightness = findViewById(R.id.deviceMonitorScreenBrightness);
        screenOrientation = findViewById(R.id.deviceMonitorScreenOrientation);
        storageUsed = findViewById(R.id.deviceMonitorStorageUsed);
        storageAvailable = findViewById(R.id.deviceMonitorStorageAvailable);
        storageTotal = findViewById(R.id.deviceMonitorStorageTotal);
        appStorageData = findViewById(R.id.deviceMonitorAppStorageData);
        appStorageCache = findViewById(R.id.deviceMonitorAppStorageCache);
        appStorageApks = findViewById(R.id.deviceMonitorAppStorageApks);
        appStorageExternal = findViewById(R.id.deviceMonitorAppStorageExternal);
        appStorageTotal = findViewById(R.id.deviceMonitorAppStorageTotal);
        networkConnection = findViewById(R.id.deviceMonitorNetworkConnection);
        networkReceived = findViewById(R.id.deviceMonitorNetworkReceived);
        networkSent = findViewById(R.id.deviceMonitorNetworkSent);
        thermalStatus = findViewById(R.id.deviceMonitorThermalStatus);
        powerSaveMode = findViewById(R.id.deviceMonitorPowerSaveMode);
        systemManufacturer = findViewById(R.id.deviceMonitorSystemManufacturer);
        systemAndroidVersion = findViewById(R.id.deviceMonitorSystemAndroidVersion);
        systemSecurityPatch = findViewById(R.id.deviceMonitorSystemSecurityPatch);
        systemUptime = findViewById(R.id.deviceMonitorSystemUptime);
        updatedAt = findViewById(R.id.deviceMonitorUpdatedAt);
        chartTimeRange = findViewById(R.id.deviceMonitorChartTimeRange);
        cpuChart = findViewById(R.id.deviceMonitorCpuChart);
        memoryChart = findViewById(R.id.deviceMonitorMemoryChart);
        appMemoryChart = findViewById(R.id.deviceMonitorAppMemoryChart);
        javaHeapChart = findViewById(R.id.deviceMonitorJavaHeapChart);
        nativeHeapChart = findViewById(R.id.deviceMonitorNativeHeapChart);
        batteryChart = findViewById(R.id.deviceMonitorBatteryChart);
        batteryTemperatureChart = findViewById(R.id.deviceMonitorBatteryTemperatureChart);
        screenChart = findViewById(R.id.deviceMonitorScreenChart);
        storageChart = findViewById(R.id.deviceMonitorStorageChart);
        appStorageChart = findViewById(R.id.deviceMonitorAppStorageChart);
        networkChart = findViewById(R.id.deviceMonitorNetworkChart);
        thermalChart = findViewById(R.id.deviceMonitorThermalChart);
    }

    private void updateStaticDeviceInformation() {
        String model = Build.MODEL == null || Build.MODEL.trim().isEmpty()
                ? getString(R.string.device_monitor_unavailable) : Build.MODEL;
        String soc = Build.HARDWARE == null || Build.HARDWARE.trim().isEmpty()
                ? getString(R.string.device_monitor_unavailable) : Build.HARDWARE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && Build.SOC_MODEL != null && !Build.SOC_MODEL.trim().isEmpty()) {
            soc = Build.SOC_MODEL;
        }
        cpuModel.setText(getString(R.string.device_monitor_cpu_model_value, model, soc));
        cpuCores.setText(getString(R.string.device_monitor_cpu_cores_value,
                Runtime.getRuntime().availableProcessors(), String.join(", ", Build.SUPPORTED_ABIS)));
        systemManufacturer.setText(getString(R.string.device_monitor_system_manufacturer_value,
                Build.MANUFACTURER == null || Build.MANUFACTURER.trim().isEmpty()
                        ? getString(R.string.device_monitor_unavailable) : Build.MANUFACTURER));
        systemAndroidVersion.setText(getString(R.string.device_monitor_system_android_value,
                Build.VERSION.RELEASE, Build.VERSION.SDK_INT));
        systemSecurityPatch.setText(getString(R.string.device_monitor_system_security_patch_value,
                Build.VERSION.SECURITY_PATCH == null || Build.VERSION.SECURITY_PATCH.trim().isEmpty()
                        ? getString(R.string.device_monitor_unavailable) : Build.VERSION.SECURITY_PATCH));

        DisplayManager displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display display = displayManager == null ? null
                : displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        if (display != null) {
            Display.Mode mode = display.getMode();
            if (mode != null && mode.getPhysicalWidth() > 0 && mode.getPhysicalHeight() > 0) {
                screenResolution.setText(getString(R.string.device_monitor_resolution_value,
                        mode.getPhysicalWidth(), mode.getPhysicalHeight()));
            } else {
                screenResolution.setText(R.string.device_monitor_unavailable);
            }
            float refreshRate = display.getRefreshRate();
            screenRefreshRate.setText(refreshRate > 0f
                    ? getString(R.string.device_monitor_refresh_rate_value, refreshRate)
                    : getString(R.string.device_monitor_unavailable));
        } else {
            screenResolution.setText(R.string.device_monitor_unavailable);
            screenRefreshRate.setText(R.string.device_monitor_unavailable);
        }
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        screenDensity.setText(getString(R.string.device_monitor_density_value,
                metrics.densityDpi, metrics.xdpi, metrics.ydpi));
        updateScreenDynamicInformation();
    }

    private void collectAndRender() {
        long now = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime();
        CpuTimes cpuTimes = readCpuTimes();
        float systemCpuPercent = Float.NaN;
        if (cpuTimes != null && previousCpuTotal >= 0L && cpuTimes.total > previousCpuTotal) {
            long totalDelta = cpuTimes.total - previousCpuTotal;
            long idleDelta = Math.max(0L, cpuTimes.idle - previousCpuIdle);
            systemCpuPercent = clampPercent(100f * (totalDelta - Math.min(totalDelta, idleDelta))
                    / (float) totalDelta);
        }
        if (cpuTimes != null) {
            previousCpuTotal = cpuTimes.total;
            previousCpuIdle = cpuTimes.idle;
        } else {
            previousCpuTotal = -1L;
            previousCpuIdle = -1L;
        }

        long appCpuTime = Process.getElapsedCpuTime();
        float appCpuPercent = Float.NaN;
        if (previousAppCpuTime >= 0L && previousElapsedTime >= 0L && elapsed > previousElapsedTime) {
            long cpuDelta = Math.max(0L, appCpuTime - previousAppCpuTime);
            long elapsedDelta = elapsed - previousElapsedTime;
            int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
            appCpuPercent = clampPercent(100f * cpuDelta / (float) (elapsedDelta * cores));
        }
        previousAppCpuTime = appCpuTime;
        previousElapsedTime = elapsed;

        ActivityManager.MemoryInfo memoryInfo = new ActivityManager.MemoryInfo();
        ActivityManager activityManager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        float memoryUsedPercent = Float.NaN;
        float memoryAvailablePercent = Float.NaN;
        float appPssMegabytes = Float.NaN;
        if (activityManager != null) {
            activityManager.getMemoryInfo(memoryInfo);
            if (memoryInfo.totalMem > 0L) {
                memoryUsedPercent = clampPercent(100f * (memoryInfo.totalMem - memoryInfo.availMem)
                        / (float) memoryInfo.totalMem);
                memoryAvailablePercent = clampPercent(100f * memoryInfo.availMem
                        / (float) memoryInfo.totalMem);
            }
            memoryUsed.setText(formatBytes(Math.max(0L, memoryInfo.totalMem - memoryInfo.availMem)));
            memoryAvailable.setText(formatBytes(memoryInfo.availMem));
            memoryTotal.setText(formatBytes(memoryInfo.totalMem));
            try {
                Debug.MemoryInfo[] processMemory = activityManager.getProcessMemoryInfo(
                        new int[]{Process.myPid()});
                if (processMemory != null && processMemory.length > 0) {
                    appPssMegabytes = processMemory[0].getTotalPss() / 1024f;
                    appMemory.setText(getString(R.string.device_monitor_memory_app_value,
                            formatMegabytes(appPssMegabytes)));
                } else {
                    appMemory.setText(R.string.device_monitor_unavailable);
                }
            } catch (RuntimeException ignored) {
                appMemory.setText(R.string.device_monitor_unavailable);
            }
        } else {
            setUnavailable(memoryUsed, memoryAvailable, memoryTotal, appMemory);
        }
        Runtime runtime = Runtime.getRuntime();
        long javaHeapUsed = Math.max(0L, runtime.totalMemory() - runtime.freeMemory());
        long javaHeapMaximum = Math.max(0L, runtime.maxMemory());
        long nativeHeapAllocated = Math.max(0L, Debug.getNativeHeapAllocatedSize());
        long nativeHeapSize = Math.max(0L, Debug.getNativeHeapSize());
        appJavaHeap.setText(getString(R.string.device_monitor_memory_heap_value,
                formatMegabytes(javaHeapUsed / (1024f * 1024f)),
                formatMegabytes(javaHeapMaximum / (1024f * 1024f))));
        appNativeHeap.setText(getString(R.string.device_monitor_memory_app_value,
                formatMegabytes(nativeHeapAllocated / (1024f * 1024f))));
        appNativeHeapSize.setText(getString(R.string.device_monitor_memory_app_value,
                formatMegabytes(nativeHeapSize / (1024f * 1024f))));

        requestAppStorageScan(elapsed);
        AppStorageInfo appStorage = latestAppStorageInfo;
        updateAppStorageViews(appStorage);

        StorageInfo storage = readStorageInfo();
        if (storage.totalBytes > 0L) {
            storageUsed.setText(formatStorageBytes(storage.usedBytes));
            storageAvailable.setText(formatStorageBytes(storage.availableBytes));
            storageTotal.setText(formatStorageBytes(storage.totalBytes));
        } else {
            setUnavailable(storageUsed, storageAvailable, storageTotal);
        }

        NetworkInfo network = readNetworkInfo(elapsed);
        networkConnection.setText(network.connectionLabel);
        networkReceived.setText(network.rxBytes >= 0L
                ? formatStorageBytes(network.rxBytes) : getString(R.string.device_monitor_unavailable));
        networkSent.setText(network.txBytes >= 0L
                ? formatStorageBytes(network.txBytes) : getString(R.string.device_monitor_unavailable));

        ThermalInfo thermal = readThermalInfo();
        thermalStatus.setText(thermal.statusLabel);
        powerSaveMode.setText(thermal.powerSaveLabel);
        systemUptime.setText(formatUptime(elapsed));

        BatteryInfo battery = readBatteryInfo();
        if (battery.level >= 0) {
            batteryLevel.setText(getString(R.string.device_monitor_battery_level_value, battery.level));
        } else {
            batteryLevel.setText(R.string.device_monitor_unavailable);
        }
        batteryState.setText(battery.statusLabel);
        batteryTemperature.setText(battery.temperatureTenthsC >= 0
                ? getString(R.string.device_monitor_temperature_value,
                        battery.temperatureTenthsC / 10f)
                : getString(R.string.device_monitor_unavailable));
        batteryVoltage.setText(battery.voltageMv > 0
                ? getString(R.string.device_monitor_voltage_value, battery.voltageMv)
                : getString(R.string.device_monitor_unavailable));
        batteryCurrent.setText(battery.currentMicroamps != Integer.MIN_VALUE
                ? getString(R.string.device_monitor_current_value, battery.currentMicroamps / 1000f)
                : getString(R.string.device_monitor_unavailable));
        batteryAverageCurrent.setText(battery.averageCurrentMicroamps != Integer.MIN_VALUE
                ? getString(R.string.device_monitor_current_value, battery.averageCurrentMicroamps / 1000f)
                : getString(R.string.device_monitor_unavailable));
        batteryChargeCounter.setText(battery.chargeCounterMicroampHours != Integer.MIN_VALUE
                ? getString(R.string.device_monitor_charge_counter_value,
                        battery.chargeCounterMicroampHours / 1000f)
                : getString(R.string.device_monitor_unavailable));
        batteryHealth.setText(battery.healthLabel);

        updateScreenDynamicInformation();
        cpuUsage.setText(Float.isFinite(systemCpuPercent)
                ? getString(R.string.device_monitor_percent_value, systemCpuPercent)
                : getString(R.string.device_monitor_unavailable));
        appCpuUsage.setText(Float.isFinite(appCpuPercent)
                ? getString(R.string.device_monitor_percent_value, appCpuPercent)
                : getString(R.string.device_monitor_unavailable));

        float batteryPercent = battery.level >= 0 ? battery.level : Float.NaN;
        float brightnessPercent = readScreenBrightnessPercent();
        float storageUsedPercent = storage.totalBytes > 0L
                ? clampPercent(100f * storage.usedBytes / (float) storage.totalBytes) : Float.NaN;
        float storageAvailablePercent = storage.totalBytes > 0L
                ? clampPercent(100f * storage.availableBytes / (float) storage.totalBytes) : Float.NaN;
        float batteryTemperatureC = battery.temperatureTenthsC >= 0
                ? battery.temperatureTenthsC / 10f : Float.NaN;
        samples.add(new Sample(now, systemCpuPercent, appCpuPercent, memoryUsedPercent,
                memoryAvailablePercent, appPssMegabytes,
                javaHeapUsed / (1024f * 1024f), javaHeapMaximum / (1024f * 1024f),
                nativeHeapAllocated / (1024f * 1024f), nativeHeapSize / (1024f * 1024f),
                batteryPercent, batteryTemperatureC, brightnessPercent,
                storageUsedPercent, storageAvailablePercent,
                bytesToMegabytes(appStorage.dataBytes), bytesToMegabytes(appStorage.cacheBytes),
                bytesToMegabytes(appStorage.apkBytes), bytesToMegabytes(appStorage.externalBytes),
                bytesToMegabytes(appStorage.totalBytes),
                network.rxRateKilobytesPerSecond, network.txRateKilobytesPerSecond,
                thermal.statusValue));
        if (samples.size() > MAX_SAMPLES + 60) {
            samples.subList(0, samples.size() - MAX_SAMPLES).clear();
        }
        updatedAt.setText(getString(R.string.device_monitor_updated_at,
                android.text.format.DateFormat.getTimeFormat(this).format(now)));
        renderCharts();
    }

    private void updateScreenDynamicInformation() {
        DisplayManager displayManager = (DisplayManager) getSystemService(DISPLAY_SERVICE);
        Display display = displayManager == null ? null
                : displayManager.getDisplay(Display.DEFAULT_DISPLAY);
        if (display != null && display.getRefreshRate() > 0f) {
            screenRefreshRate.setText(getString(R.string.device_monitor_refresh_rate_value,
                    display.getRefreshRate()));
        } else {
            screenRefreshRate.setText(R.string.device_monitor_unavailable);
        }
        int brightness = readScreenBrightnessPercentRaw();
        if (brightness >= 0) {
            screenBrightness.setText(getString(R.string.device_monitor_percent_value, (float) brightness));
        } else {
            screenBrightness.setText(R.string.device_monitor_unavailable);
        }
        int orientation = getResources().getConfiguration().orientation;
        int orientationLabel = orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                ? R.string.device_monitor_orientation_landscape
                : orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
                ? R.string.device_monitor_orientation_portrait
                : R.string.device_monitor_unavailable;
        screenOrientation.setText(orientationLabel);
    }

    private int readScreenBrightnessPercentRaw() {
        try {
            int brightness = Settings.System.getInt(getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS);
            return Math.round(clampPercent(brightness * 100f / 255f));
        } catch (Settings.SettingNotFoundException | SecurityException ignored) {
            return -1;
        }
    }

    private float readScreenBrightnessPercent() {
        int brightness = readScreenBrightnessPercentRaw();
        return brightness >= 0 ? brightness : Float.NaN;
    }

    private BatteryInfo readBatteryInfo() {
        BatteryInfo result = new BatteryInfo();
        Intent batteryIntent = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (batteryIntent == null) {
            result.statusLabel = getString(R.string.device_monitor_unavailable);
            result.healthLabel = getString(R.string.device_monitor_unavailable);
            return result;
        }
        int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        result.level = level >= 0 && scale > 0 ? Math.round(100f * level / scale) : -1;
        result.temperatureTenthsC = batteryIntent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
        result.voltageMv = batteryIntent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
        result.statusLabel = getBatteryStatusLabel(
                batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1),
                batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0));
        result.healthLabel = getBatteryHealthLabel(
                batteryIntent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1));
        BatteryManager batteryManager = (BatteryManager) getSystemService(BATTERY_SERVICE);
        if (batteryManager != null) {
            result.currentMicroamps = batteryManager.getIntProperty(
                    BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            result.averageCurrentMicroamps = batteryManager.getIntProperty(
                    BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE);
            int chargeCounter = batteryManager.getIntProperty(
                    BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
            result.chargeCounterMicroampHours = chargeCounter > 0
                    ? chargeCounter : Integer.MIN_VALUE;
        }
        return result;
    }

    private void requestAppStorageScan(long elapsedRealtime) {
        if (lastAppStorageScanElapsed >= 0L
                && elapsedRealtime - lastAppStorageScanElapsed < APP_STORAGE_SCAN_INTERVAL_MILLIS) {
            return;
        }
        if (!appStorageScanRunning.compareAndSet(false, true)) return;
        lastAppStorageScanElapsed = elapsedRealtime;
        try {
            appStorageExecutor.execute(() -> {
                AppStorageInfo result;
                try {
                    result = readAppStorageInfo();
                } catch (RuntimeException ignored) {
                    result = new AppStorageInfo();
                } finally {
                    appStorageScanRunning.set(false);
                }
                if (activityDestroyed) return;
                final AppStorageInfo storageInfo = result;
                handler.post(() -> {
                    if (activityDestroyed) return;
                    latestAppStorageInfo = storageInfo;
                    updateAppStorageViews(storageInfo);
                    renderCharts();
                });
            });
        } catch (RuntimeException rejected) {
            appStorageScanRunning.set(false);
        }
    }

    private AppStorageInfo readAppStorageInfo() {
        long dataBytes = directorySize(getDataDir());
        long cacheBytes = directorySize(getCacheDir());
        long apkBytes = applicationApkSize();
        long externalBytes = externalAppStorageSize();
        long totalBytes = dataBytes >= 0L && apkBytes >= 0L && externalBytes >= 0L
                ? safeAdd(safeAdd(dataBytes, apkBytes), externalBytes) : -1L;
        return new AppStorageInfo(dataBytes, cacheBytes, apkBytes, externalBytes, totalBytes);
    }

    private long applicationApkSize() {
        android.content.pm.ApplicationInfo info = getApplicationInfo();
        long total = fileSize(info.sourceDir == null ? null : new File(info.sourceDir));
        if (total < 0L) return -1L;
        if (info.splitSourceDirs != null) {
            for (String split : info.splitSourceDirs) {
                long splitBytes = fileSize(split == null ? null : new File(split));
                if (splitBytes < 0L) return -1L;
                total = safeAdd(total, splitBytes);
            }
        }
        return total;
    }

    private long externalAppStorageSize() {
        File[] filesDirectories = getExternalFilesDirs(null);
        File[] cacheDirectories = getExternalCacheDirs();
        if (!hasStorageDirectory(filesDirectories)
                || !hasStorageDirectory(cacheDirectories)) {
            return -1L;
        }

        long total = 0L;
        File[][] directories = {filesDirectories, cacheDirectories};
        for (File[] group : directories) {
            for (File directory : group) {
                if (directory == null) continue;
                String state = Environment.getExternalStorageState(directory);
                if (!Environment.MEDIA_MOUNTED.equals(state)
                        && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(state)) {
                    return -1L;
                }
                long size = directorySize(directory);
                if (size < 0L) return -1L;
                total = safeAdd(total, size);
            }
        }
        return total;
    }

    private static boolean hasStorageDirectory(File[] directories) {
        if (directories == null) return false;
        for (File directory : directories) {
            if (directory != null) return true;
        }
        return false;
    }

    private static long directorySize(File directory) {
        if (directory == null) return -1L;
        try {
            if (!directory.exists()) return 0L;
            if (!directory.isDirectory()) return Math.max(0L, directory.length());
            final long[] total = {0L};
            Files.walkFileTree(directory.toPath(), new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes)
                        throws IOException {
                    total[0] = safeAdd(total[0], Math.max(0L, attributes.size()));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exception)
                        throws IOException {
                    throw exception;
                }
            });
            return total[0];
        } catch (IOException | SecurityException ignored) {
            return -1L;
        }
    }

    private static long fileSize(File file) {
        if (file == null) return -1L;
        try {
            if (!file.exists()) return 0L;
            return file.isFile() ? Math.max(0L, file.length()) : -1L;
        } catch (SecurityException ignored) {
            return -1L;
        }
    }

    private float bytesToMegabytes(long bytes) {
        return bytes >= 0L ? bytes / (1024f * 1024f) : Float.NaN;
    }

    private static long safeAdd(long first, long second) {
        if (second > 0L && first > Long.MAX_VALUE - second) return Long.MAX_VALUE;
        return first + second;
    }

    private void updateAppStorageViews(AppStorageInfo info) {
        setStorageValue(appStorageData, info.dataBytes);
        setStorageValue(appStorageCache, info.cacheBytes);
        setStorageValue(appStorageApks, info.apkBytes);
        setStorageValue(appStorageExternal, info.externalBytes);
        setStorageValue(appStorageTotal, info.totalBytes);
    }

    private void setStorageValue(TextView view, long bytes) {
        view.setText(bytes >= 0L ? formatStorageBytes(bytes)
                : getString(R.string.device_monitor_unavailable));
    }

    private StorageInfo readStorageInfo() {
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            long total = stat.getTotalBytes();
            long free = stat.getFreeBytes();
            long available = stat.getAvailableBytes();
            if (total <= 0L || free < 0L || available < 0L) return new StorageInfo();
            free = Math.min(total, free);
            available = Math.min(free, available);
            return new StorageInfo(total, available, Math.max(0L, total - free));
        } catch (IllegalArgumentException | SecurityException ignored) {
            return new StorageInfo();
        }
    }

    private NetworkInfo readNetworkInfo(long elapsedRealtime) {
        NetworkInfo result = new NetworkInfo();
        ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        Network activeNetwork = manager == null ? null : manager.getActiveNetwork();
        NetworkCapabilities capabilities = activeNetwork == null || manager == null
                ? null : manager.getNetworkCapabilities(activeNetwork);
        if (capabilities == null) {
            result.connectionLabel = getString(R.string.device_monitor_network_disconnected);
        } else {
            int transport = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    ? R.string.device_monitor_network_vpn
                    : capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    ? R.string.device_monitor_network_wifi
                    : capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    ? R.string.device_monitor_network_cellular
                    : capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    ? R.string.device_monitor_network_ethernet
                    : capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)
                    ? R.string.device_monitor_network_bluetooth
                    : R.string.device_monitor_network_other;
            int internet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ? R.string.device_monitor_network_internet_available
                    : capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    ? R.string.device_monitor_network_internet_limited
                    : R.string.device_monitor_network_no_internet;
            result.connectionLabel = getString(R.string.device_monitor_network_connection_value,
                    getString(transport), getString(internet));
        }

        long rx = TrafficStats.getUidRxBytes(Process.myUid());
        long tx = TrafficStats.getUidTxBytes(Process.myUid());
        result.rxBytes = rx >= 0L ? rx : -1L;
        result.txBytes = tx >= 0L ? tx : -1L;
        if (rx >= 0L && tx >= 0L && previousNetworkRxBytes >= 0L
                && previousNetworkTxBytes >= 0L && previousNetworkSampleElapsed >= 0L
                && elapsedRealtime > previousNetworkSampleElapsed
                && rx >= previousNetworkRxBytes && tx >= previousNetworkTxBytes) {
            float seconds = (elapsedRealtime - previousNetworkSampleElapsed) / 1000f;
            result.rxRateKilobytesPerSecond =
                    (rx - previousNetworkRxBytes) / seconds / 1024f;
            result.txRateKilobytesPerSecond =
                    (tx - previousNetworkTxBytes) / seconds / 1024f;
        }
        previousNetworkRxBytes = rx;
        previousNetworkTxBytes = tx;
        previousNetworkSampleElapsed = elapsedRealtime;
        return result;
    }

    private ThermalInfo readThermalInfo() {
        ThermalInfo result = new ThermalInfo();
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager == null) {
            result.statusLabel = getString(R.string.device_monitor_unavailable);
            result.powerSaveLabel = getString(R.string.device_monitor_unavailable);
            return result;
        }
        int status = powerManager.getCurrentThermalStatus();
        result.statusValue = status >= PowerManager.THERMAL_STATUS_NONE
                && status <= PowerManager.THERMAL_STATUS_SHUTDOWN ? status : Float.NaN;
        switch (status) {
            case PowerManager.THERMAL_STATUS_NONE:
                result.statusLabel = getString(R.string.device_monitor_thermal_none);
                break;
            case PowerManager.THERMAL_STATUS_LIGHT:
                result.statusLabel = getString(R.string.device_monitor_thermal_light);
                break;
            case PowerManager.THERMAL_STATUS_MODERATE:
                result.statusLabel = getString(R.string.device_monitor_thermal_moderate);
                break;
            case PowerManager.THERMAL_STATUS_SEVERE:
                result.statusLabel = getString(R.string.device_monitor_thermal_severe);
                break;
            case PowerManager.THERMAL_STATUS_CRITICAL:
                result.statusLabel = getString(R.string.device_monitor_thermal_critical);
                break;
            case PowerManager.THERMAL_STATUS_EMERGENCY:
                result.statusLabel = getString(R.string.device_monitor_thermal_emergency);
                break;
            case PowerManager.THERMAL_STATUS_SHUTDOWN:
                result.statusLabel = getString(R.string.device_monitor_thermal_shutdown);
                break;
            default:
                result.statusValue = Float.NaN;
                result.statusLabel = getString(R.string.device_monitor_unavailable);
                break;
        }
        result.powerSaveLabel = getString(powerManager.isPowerSaveMode()
                ? R.string.device_monitor_power_save_on
                : R.string.device_monitor_power_save_off);
        return result;
    }

    private String formatStorageBytes(long bytes) {
        if (bytes < 0L) return getString(R.string.device_monitor_unavailable);
        String[] units = {
                getString(R.string.device_monitor_unit_bytes),
                getString(R.string.device_monitor_unit_kilobytes),
                getString(R.string.device_monitor_unit_megabytes),
                getString(R.string.device_monitor_unit_gigabytes),
                getString(R.string.device_monitor_unit_terabytes)
        };
        double value = bytes;
        int unit = 0;
        while (value >= 1024d && unit < units.length - 1) {
            value /= 1024d;
            unit++;
        }
        NumberFormat format = NumberFormat.getNumberInstance();
        format.setMaximumFractionDigits(unit == 0 ? 0 : 1);
        format.setMinimumFractionDigits(0);
        return getString(R.string.device_monitor_storage_value, format.format(value), units[unit]);
    }

    private String formatUptime(long elapsedRealtime) {
        long totalSeconds = Math.max(0L, elapsedRealtime / 1000L);
        long days = totalSeconds / 86400L;
        long hours = (totalSeconds % 86400L) / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        return getString(R.string.device_monitor_uptime_value, days, hours, minutes, seconds);
    }

    private String getBatteryStatusLabel(int status, int plugged) {
        if (status == BatteryManager.BATTERY_STATUS_CHARGING) {
            if (plugged == BatteryManager.BATTERY_PLUGGED_USB) {
                return getString(R.string.device_monitor_battery_charging_usb);
            }
            if (plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS) {
                return getString(R.string.device_monitor_battery_charging_wireless);
            }
            return getString(R.string.device_monitor_battery_charging);
        }
        if (status == BatteryManager.BATTERY_STATUS_FULL) {
            return getString(R.string.device_monitor_battery_full);
        }
        if (status == BatteryManager.BATTERY_STATUS_DISCHARGING) {
            return getString(R.string.device_monitor_battery_discharging);
        }
        if (status == BatteryManager.BATTERY_STATUS_NOT_CHARGING) {
            return getString(R.string.device_monitor_battery_not_charging);
        }
        return getString(R.string.device_monitor_unavailable);
    }

    private String getBatteryHealthLabel(int health) {
        switch (health) {
            case BatteryManager.BATTERY_HEALTH_GOOD:
                return getString(R.string.device_monitor_battery_health_good);
            case BatteryManager.BATTERY_HEALTH_OVERHEAT:
                return getString(R.string.device_monitor_battery_health_overheat);
            case BatteryManager.BATTERY_HEALTH_DEAD:
                return getString(R.string.device_monitor_battery_health_dead);
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE:
                return getString(R.string.device_monitor_battery_health_over_voltage);
            case BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE:
                return getString(R.string.device_monitor_battery_health_failure);
            case BatteryManager.BATTERY_HEALTH_COLD:
                return getString(R.string.device_monitor_battery_health_cold);
            case BatteryManager.BATTERY_HEALTH_UNKNOWN:
            default:
                return getString(R.string.device_monitor_unavailable);
        }
    }

    private CpuTimes readCpuTimes() {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/stat"))) {
            String line = reader.readLine();
            if (line == null || !line.startsWith("cpu ")) return null;
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 5) return null;
            long total = 0L;
            for (int i = 1; i < fields.length && i <= 8; i++) {
                total += Long.parseLong(fields[i]);
            }
            long idle = Long.parseLong(fields[4]);
            if (fields.length > 5) idle += Long.parseLong(fields[5]);
            return new CpuTimes(total, idle);
        } catch (IOException | NumberFormatException | SecurityException ignored) {
            return null;
        }
    }

    private void renderCharts() {
        long now = System.currentTimeMillis();
        long rangeStart = now - RANGE_MINUTES[chartRangeIndex] * 60_000L;
        ArrayList<Sample> visible = new ArrayList<>();
        for (Sample sample : samples) {
            if (sample.time >= rangeStart) visible.add(sample);
        }
        if (visible.size() > MAX_CHART_POINTS) {
            ArrayList<Sample> reduced = new ArrayList<>(MAX_CHART_POINTS);
            double step = (visible.size() - 1d) / (MAX_CHART_POINTS - 1d);
            for (int i = 0; i < MAX_CHART_POINTS; i++) {
                reduced.add(visible.get((int) Math.round(i * step)));
            }
            visible = reduced;
        }
        int count = visible.size();
        long[] times = new long[count];
        float[][] cpuValues = new float[2][count];
        float[][] memoryValues = new float[2][count];
        float[][] appMemoryValues = new float[1][count];
        float[][] javaHeapValues = new float[2][count];
        float[][] nativeHeapValues = new float[2][count];
        float[][] batteryValues = new float[1][count];
        float[][] batteryTemperatureValues = new float[1][count];
        float[][] screenValues = new float[1][count];
        float[][] storageValues = new float[2][count];
        float[][] appStorageValues = new float[5][count];
        float[][] networkValues = new float[2][count];
        float[][] thermalValues = new float[1][count];
        for (int i = 0; i < count; i++) {
            Sample sample = visible.get(i);
            times[i] = sample.time;
            cpuValues[0][i] = sample.cpuPercent;
            cpuValues[1][i] = sample.appCpuPercent;
            memoryValues[0][i] = sample.memoryPercent;
            memoryValues[1][i] = sample.memoryAvailablePercent;
            appMemoryValues[0][i] = sample.appPssMegabytes;
            javaHeapValues[0][i] = sample.javaHeapUsedMegabytes;
            javaHeapValues[1][i] = sample.javaHeapMaximumMegabytes;
            nativeHeapValues[0][i] = sample.nativeHeapAllocatedMegabytes;
            nativeHeapValues[1][i] = sample.nativeHeapSizeMegabytes;
            batteryValues[0][i] = sample.batteryPercent;
            batteryTemperatureValues[0][i] = sample.batteryTemperatureC;
            screenValues[0][i] = sample.brightnessPercent;
            storageValues[0][i] = sample.storageUsedPercent;
            storageValues[1][i] = sample.storageAvailablePercent;
            appStorageValues[0][i] = sample.appStorageTotalMegabytes;
            appStorageValues[1][i] = sample.appStorageDataMegabytes;
            appStorageValues[2][i] = sample.appStorageCacheMegabytes;
            appStorageValues[3][i] = sample.appStorageApkMegabytes;
            appStorageValues[4][i] = sample.appStorageExternalMegabytes;
            networkValues[0][i] = sample.networkRxRateKilobytesPerSecond;
            networkValues[1][i] = sample.networkTxRateKilobytesPerSecond;
            thermalValues[0][i] = sample.thermalStatus;
        }
        long firstTime = rangeStart;
        cpuChart.setChartData(getString(R.string.device_monitor_cpu_chart_title),
                new String[]{getString(R.string.device_monitor_cpu_chart_series),
                        getString(R.string.device_monitor_cpu_chart_app_series)},
                cpuValues, getString(R.string.device_monitor_percent_unit), times, firstTime, now);
        memoryChart.setChartData(getString(R.string.device_monitor_memory_chart_title),
                new String[]{getString(R.string.device_monitor_memory_chart_series),
                        getString(R.string.device_monitor_memory_available_series)},
                memoryValues, getString(R.string.device_monitor_percent_unit), times, firstTime, now);
        appMemoryChart.setChartData(getString(R.string.device_monitor_memory_app_chart_title),
                new String[]{getString(R.string.device_monitor_memory_app_chart_series)},
                appMemoryValues, getString(R.string.device_monitor_memory_unit), times, firstTime, now);
        javaHeapChart.setChartData(getString(R.string.device_monitor_java_heap_chart_title),
                new String[]{getString(R.string.device_monitor_java_heap_used_series),
                        getString(R.string.device_monitor_java_heap_max_series)},
                javaHeapValues, getString(R.string.device_monitor_memory_unit), times, firstTime, now);
        nativeHeapChart.setChartData(getString(R.string.device_monitor_native_heap_chart_title),
                new String[]{getString(R.string.device_monitor_native_heap_allocated_series),
                        getString(R.string.device_monitor_native_heap_size_series)},
                nativeHeapValues, getString(R.string.device_monitor_memory_unit), times, firstTime, now);
        batteryChart.setChartData(getString(R.string.device_monitor_battery_chart_title),
                new String[]{getString(R.string.device_monitor_battery_chart_series)},
                batteryValues, getString(R.string.device_monitor_percent_unit), times, firstTime, now);
        batteryTemperatureChart.setChartData(
                getString(R.string.device_monitor_battery_temperature_chart_title),
                new String[]{getString(R.string.device_monitor_battery_temperature_chart_series)},
                batteryTemperatureValues, getString(R.string.device_monitor_temperature_unit),
                times, firstTime, now);
        screenChart.setChartData(getString(R.string.device_monitor_screen_chart_title),
                new String[]{getString(R.string.device_monitor_screen_chart_series)},
                screenValues, getString(R.string.device_monitor_percent_unit), times, firstTime, now);
        storageChart.setChartData(getString(R.string.device_monitor_storage_chart_title),
                new String[]{getString(R.string.device_monitor_storage_chart_series),
                        getString(R.string.device_monitor_storage_available_series)},
                storageValues, getString(R.string.device_monitor_percent_unit), times, firstTime, now);
        appStorageChart.setChartData(getString(R.string.device_monitor_app_storage_chart_title),
                new String[]{getString(R.string.device_monitor_app_storage_total_series),
                        getString(R.string.device_monitor_app_storage_data_series),
                        getString(R.string.device_monitor_app_storage_cache_series),
                        getString(R.string.device_monitor_app_storage_apk_series),
                        getString(R.string.device_monitor_app_storage_external_series)},
                appStorageValues, getString(R.string.device_monitor_memory_unit), times, firstTime, now);
        networkChart.setChartData(getString(R.string.device_monitor_network_chart_title),
                new String[]{getString(R.string.device_monitor_network_rx_series),
                        getString(R.string.device_monitor_network_tx_series)},
                networkValues, getString(R.string.device_monitor_network_rate_unit),
                times, firstTime, now);
        thermalChart.setChartData(getString(R.string.device_monitor_thermal_chart_title),
                new String[]{getString(R.string.device_monitor_thermal_chart_series)},
                thermalValues, getString(R.string.device_monitor_thermal_level_unit), times, firstTime, now);
    }

    private String formatBytes(long bytes) {
        return getString(R.string.device_monitor_memory_value, formatMegabytes(bytes / (1024f * 1024f)));
    }

    private String formatMegabytes(float megabytes) {
        NumberFormat format = NumberFormat.getNumberInstance();
        format.setMaximumFractionDigits(1);
        format.setMinimumFractionDigits(0);
        return format.format(megabytes);
    }

    private float clampPercent(float value) {
        if (!Float.isFinite(value)) return Float.NaN;
        return Math.max(0f, Math.min(100f, value));
    }

    private void setUnavailable(TextView... views) {
        for (TextView view : views) view.setText(R.string.device_monitor_unavailable);
    }

    private void resetCpuBaselines() {
        previousCpuTotal = -1L;
        previousCpuIdle = -1L;
        previousAppCpuTime = -1L;
        previousElapsedTime = -1L;
        previousNetworkRxBytes = -1L;
        previousNetworkTxBytes = -1L;
        previousNetworkSampleElapsed = -1L;
    }

    @Override
    public Object onRetainCustomNonConfigurationInstance() {
        return new RetainedMonitorState(samples);
    }

    private static final class RetainedMonitorState {
        final ArrayList<Sample> samples;

        RetainedMonitorState(ArrayList<Sample> samples) {
            this.samples = samples;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(sampler);
        handler.post(sampler);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(sampler);
        resetCpuBaselines();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        activityDestroyed = true;
        handler.removeCallbacks(sampler);
        appStorageExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    private static final class CpuTimes {
        final long total;
        final long idle;

        CpuTimes(long total, long idle) {
            this.total = total;
            this.idle = idle;
        }
    }

    private static final class BatteryInfo {
        int level = -1;
        int temperatureTenthsC = -1;
        int voltageMv = -1;
        int currentMicroamps = Integer.MIN_VALUE;
        int averageCurrentMicroamps = Integer.MIN_VALUE;
        int chargeCounterMicroampHours = Integer.MIN_VALUE;
        String statusLabel = "";
        String healthLabel = "";
    }

    private static final class StorageInfo {
        final long totalBytes;
        final long availableBytes;
        final long usedBytes;

        StorageInfo() {
            this(0L, 0L, 0L);
        }

        StorageInfo(long totalBytes, long availableBytes, long usedBytes) {
            this.totalBytes = totalBytes;
            this.availableBytes = availableBytes;
            this.usedBytes = usedBytes;
        }
    }

    private static final class AppStorageInfo {
        final long dataBytes;
        final long cacheBytes;
        final long apkBytes;
        final long externalBytes;
        final long totalBytes;

        AppStorageInfo() {
            this(-1L, -1L, -1L, -1L, -1L);
        }

        AppStorageInfo(long dataBytes, long cacheBytes, long apkBytes,
                       long externalBytes, long totalBytes) {
            this.dataBytes = dataBytes;
            this.cacheBytes = cacheBytes;
            this.apkBytes = apkBytes;
            this.externalBytes = externalBytes;
            this.totalBytes = totalBytes;
        }
    }

    private static final class NetworkInfo {
        String connectionLabel = "";
        long rxBytes = -1L;
        long txBytes = -1L;
        float rxRateKilobytesPerSecond = Float.NaN;
        float txRateKilobytesPerSecond = Float.NaN;
    }

    private static final class ThermalInfo {
        String statusLabel = "";
        String powerSaveLabel = "";
        float statusValue = Float.NaN;
    }

    private static final class Sample {
        final long time;
        final float cpuPercent;
        final float appCpuPercent;
        final float memoryPercent;
        final float memoryAvailablePercent;
        final float appPssMegabytes;
        final float javaHeapUsedMegabytes;
        final float javaHeapMaximumMegabytes;
        final float nativeHeapAllocatedMegabytes;
        final float nativeHeapSizeMegabytes;
        final float batteryPercent;
        final float batteryTemperatureC;
        final float brightnessPercent;
        final float storageUsedPercent;
        final float storageAvailablePercent;
        final float appStorageTotalMegabytes;
        final float appStorageDataMegabytes;
        final float appStorageCacheMegabytes;
        final float appStorageApkMegabytes;
        final float appStorageExternalMegabytes;
        final float networkRxRateKilobytesPerSecond;
        final float networkTxRateKilobytesPerSecond;
        final float thermalStatus;

        Sample(long time, float cpuPercent, float appCpuPercent, float memoryPercent,
               float memoryAvailablePercent, float appPssMegabytes,
               float javaHeapUsedMegabytes, float javaHeapMaximumMegabytes,
               float nativeHeapAllocatedMegabytes, float nativeHeapSizeMegabytes,
               float batteryPercent, float batteryTemperatureC, float brightnessPercent,
               float storageUsedPercent, float storageAvailablePercent,
               float appStorageDataMegabytes,
               float appStorageCacheMegabytes, float appStorageApkMegabytes,
               float appStorageExternalMegabytes, float appStorageTotalMegabytes,
               float networkRxRateKilobytesPerSecond,
               float networkTxRateKilobytesPerSecond, float thermalStatus) {
            this.time = time;
            this.cpuPercent = cpuPercent;
            this.appCpuPercent = appCpuPercent;
            this.memoryPercent = memoryPercent;
            this.memoryAvailablePercent = memoryAvailablePercent;
            this.appPssMegabytes = appPssMegabytes;
            this.javaHeapUsedMegabytes = javaHeapUsedMegabytes;
            this.javaHeapMaximumMegabytes = javaHeapMaximumMegabytes;
            this.nativeHeapAllocatedMegabytes = nativeHeapAllocatedMegabytes;
            this.nativeHeapSizeMegabytes = nativeHeapSizeMegabytes;
            this.batteryPercent = batteryPercent;
            this.batteryTemperatureC = batteryTemperatureC;
            this.brightnessPercent = brightnessPercent;
            this.storageUsedPercent = storageUsedPercent;
            this.storageAvailablePercent = storageAvailablePercent;
            this.appStorageTotalMegabytes = appStorageTotalMegabytes;
            this.appStorageDataMegabytes = appStorageDataMegabytes;
            this.appStorageCacheMegabytes = appStorageCacheMegabytes;
            this.appStorageApkMegabytes = appStorageApkMegabytes;
            this.appStorageExternalMegabytes = appStorageExternalMegabytes;
            this.networkRxRateKilobytesPerSecond = networkRxRateKilobytesPerSecond;
            this.networkTxRateKilobytesPerSecond = networkTxRateKilobytesPerSecond;
            this.thermalStatus = thermalStatus;
        }
    }
}
