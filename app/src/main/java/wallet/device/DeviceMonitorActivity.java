package wallet.device;

import android.app.ActivityManager;
import android.app.usage.StorageStatsManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.TriggerEvent;
import android.hardware.TriggerEventListener;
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
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;
import android.view.View;
import android.widget.LinearLayout;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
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
    private TextView cpuCoreUsage;
    private TextView cpuModel;
    private TextView cpuCores;
    private TextView cpuFrequencies;
    private TextView memoryUsed;
    private TextView memoryAvailable;
    private TextView memoryTotal;
    private TextView appMemory;
    private TextView appJavaHeap;
    private TextView appNativeHeap;
    private TextView appNativeHeapSize;
    private TextView memorySwapInfo;
    private TextView batteryLevel;
    private TextView batteryState;
    private TextView batteryTechnology;
    private TextView batteryTemperature;
    private TextView batteryVoltage;
    private TextView batteryCurrent;
    private TextView batteryAverageCurrent;
    private TextView batteryChargeCounter;
    private TextView batteryHealth;
    private TextView batteryFullChargeCapacity;
    private TextView batteryDesignCapacity;
    private TextView batteryCycleCount;
    private TextView batteryPower;
    private TextView batteryMaxChargingCurrent;
    private TextView batteryMaxChargingVoltage;
    private TextView batteryEstimatedTime;
    private TextView screenResolution;
    private TextView screenRefreshRate;
    private TextView screenDensity;
    private TextView screenBrightness;
    private TextView screenOrientation;
    private TextView storageUsed;
    private TextView storageAvailable;
    private TextView storageTotal;
    private TextView storageVolumes;
    private TextView appStorageData;
    private TextView appStorageCache;
    private TextView appStorageApks;
    private TextView appStorageExternal;
    private TextView appStorageTotal;
    private TextView networkConnection;
    private TextView networkReceived;
    private TextView networkSent;
    private TextView thermalStatus;
    private TextView hardwareTemperatures;
    private TextView powerSaveMode;
    private TextView systemManufacturer;
    private TextView systemBuildToggle;
    private TextView systemSensorsToggle;
    private TextView systemAndroidVersion;
    private TextView systemBuildDetails;
    private TextView systemGraphics;
    private TextView systemSecurityPatch;
    private TextView systemUptime;
    private LinearLayout systemSensors;
    private LinearLayout sensorGroupsContainer;
    private TextView sensorLiveCount;
    private TextView sensorDetectedCount;
    private TextView sensorCompassHeading;
    private TextView sensorCompassDirection;
    private View sensorCompassNeedle;
    private SensorManager sensorManager;
    private final Map<Integer, TextView> sensorValueViews = new HashMap<>();
    private final Map<Integer, TextView> sensorStatusViews = new HashMap<>();
    private final Map<Integer, View> sensorAxisContainers = new HashMap<>();
    private final Map<Integer, TextView[]> sensorAxisViews = new HashMap<>();
    private final Set<Integer> registeredSensorIds = new HashSet<>();
    private final Set<Integer> activeSensorIds = new HashSet<>();
    private final Map<Integer, Long> lastSensorEventElapsed = new HashMap<>();
    private float[] latestAcceleration;
    private float[] latestMagneticField;
    private final float[] compassRotationMatrix = new float[9];
    private final float[] compassOrientation = new float[3];
    private final float[] compassDisplayRotationMatrix = new float[9];
    private long sensorMonitoringStartElapsed;
    private final Runnable sensorStatusTicker = new Runnable() {
        @Override
        public void run() {
            if (!sensorMonitoringActive || !systemSensorsExpanded || !activityResumed
                    || activityDestroyed) return;
            long now = SystemClock.elapsedRealtime();
            for (Sensor sensor : monitoredSensors) {
                int id = sensor.getId();
                if (!registeredSensorIds.contains(id) || isOneShotSensor(sensor)) continue;
                Long lastEvent = lastSensorEventElapsed.get(id);
                TextView status = sensorStatusViews.get(id);
                if (status == null) continue;
                int reportingMode = sensor.getReportingMode();
                if (lastEvent == null) {
                    if (now - sensorMonitoringStartElapsed >= 8_000L) {
                        if (reportingMode == Sensor.REPORTING_MODE_ON_CHANGE) {
                            status.setText(R.string.device_monitor_sensor_waiting_for_change);
                        } else if (reportingMode == Sensor.REPORTING_MODE_SPECIAL_TRIGGER) {
                            status.setText(R.string.device_monitor_sensor_armed);
                        } else {
                            status.setText(R.string.device_monitor_sensor_no_sample);
                        }
                    }
                } else if (reportingMode == Sensor.REPORTING_MODE_CONTINUOUS
                        && now - lastEvent >= 5_000L) {
                    if (activeSensorIds.remove(id)) updateSensorLiveCount();
                    status.setText(R.string.device_monitor_sensor_no_recent_updates);
                }
            }
            handler.postDelayed(this, 2_000L);
        }
    };
    private final List<Sensor> monitoredSensors = new ArrayList<>();
    private final Map<Integer, TriggerEventListener> sensorTriggerListeners = new HashMap<>();
    private final Map<Integer, Sensor> triggerSensors = new HashMap<>();
    private boolean sensorMonitoringActive;
    private boolean activityResumed;
    private TextView updatedAt;
    private Spinner chartTimeRange;
    private TimeSeriesChartView cpuChart;
    private TimeSeriesChartView memoryChart;
    private TimeSeriesChartView appMemoryChart;
    private TimeSeriesChartView javaHeapChart;
    private TimeSeriesChartView nativeHeapChart;
    private TimeSeriesChartView batteryChart;
    private TimeSeriesChartView batteryTemperatureChart;
    private TimeSeriesChartView batteryCurrentChart;
    private TimeSeriesChartView batteryVoltageChart;
    private TimeSeriesChartView screenChart;
    private TimeSeriesChartView storageChart;
    private TimeSeriesChartView appStorageChart;
    private TimeSeriesChartView networkChart;
    private TimeSeriesChartView thermalChart;

    private final CpuUsageReader cpuUsageReader = new CpuUsageReader();
    private long previousAppCpuTime = -1L;
    private long previousElapsedTime = -1L;
    private int chartRangeIndex = 1;
    private long previousNetworkRxBytes = -1L;
    private long previousNetworkTxBytes = -1L;
    private long previousNetworkSampleElapsed = -1L;
    private long lastAppStorageScanElapsed = -1L;
    private long lastCpuFrequencyScanElapsed = -1L;
    private long lastThermalSensorScanElapsed = -1L;
    private long lastSwapScanElapsed = -1L;
    private String latestCpuFrequencyText;
    private String latestThermalSensorText;
    private String latestSwapInfoText;
    private volatile AppStorageInfo latestAppStorageInfo = new AppStorageInfo();
    private volatile boolean activityDestroyed;
    private boolean systemBuildExpanded;
    private boolean systemSensorsExpanded;

    private final Runnable uptimeTicker = new Runnable() {
        @Override
        public void run() {
            if (activityDestroyed || isFinishing()) return;
            updateSystemUptime();
            handler.postDelayed(this, SAMPLE_INTERVAL_MILLIS);
        }
    };

    private final SensorEventListener sensorEventListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent event) {
            if (event == null || event.sensor == null || event.values == null) return;
            final Sensor sensor = event.sensor;
            final int sensorId = sensor.getId();
            final float[] values = event.values.clone();
            final String reading = formatSensorReading(sensor, values);
            final long eventElapsed = SystemClock.elapsedRealtime();
            if (!systemSensorsExpanded || activityDestroyed || !sensorMonitoringActive) return;
            TextView statusView = sensorStatusViews.get(sensorId);
            if (statusView != null) {
                statusView.setText(sensor.getReportingMode() == Sensor.REPORTING_MODE_SPECIAL_TRIGGER
                        ? R.string.device_monitor_sensor_event_received
                        : R.string.device_monitor_sensor_live);
            }
            lastSensorEventElapsed.put(sensorId, eventElapsed);
            if (activeSensorIds.add(sensorId)) updateSensorLiveCount();
            updateSensorRow(sensor, values, reading);
            updateCompass(sensor, values);
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
            if (sensor == null || accuracy != SensorManager.SENSOR_STATUS_UNRELIABLE) return;
            TextView statusView = sensorStatusViews.get(sensor.getId());
            if (statusView != null && activeSensorIds.contains(sensor.getId())) {
                statusView.setText(R.string.device_monitor_sensor_low_accuracy);
            }
        }
    };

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
        bindSystemDetailToggles();
        updateStaticDeviceInformation();
        updateSystemUptime();
        renderCharts();
    }

    private void bindViews() {
        cpuUsage = findViewById(R.id.deviceMonitorCpuUsage);
        appCpuUsage = findViewById(R.id.deviceMonitorAppCpuUsage);
        cpuCoreUsage = findViewById(R.id.deviceMonitorCpuCoreUsage);
        cpuModel = findViewById(R.id.deviceMonitorCpuModel);
        cpuCores = findViewById(R.id.deviceMonitorCpuCores);
        cpuFrequencies = findViewById(R.id.deviceMonitorCpuFrequencies);
        memoryUsed = findViewById(R.id.deviceMonitorMemoryUsed);
        memoryAvailable = findViewById(R.id.deviceMonitorMemoryAvailable);
        memoryTotal = findViewById(R.id.deviceMonitorMemoryTotal);
        appMemory = findViewById(R.id.deviceMonitorAppMemory);
        appJavaHeap = findViewById(R.id.deviceMonitorAppJavaHeap);
        appNativeHeap = findViewById(R.id.deviceMonitorAppNativeHeap);
        appNativeHeapSize = findViewById(R.id.deviceMonitorAppNativeHeapSize);
        memorySwapInfo = findViewById(R.id.deviceMonitorMemorySwapInfo);
        batteryLevel = findViewById(R.id.deviceMonitorBatteryLevel);
        batteryState = findViewById(R.id.deviceMonitorBatteryState);
        batteryTechnology = findViewById(R.id.deviceMonitorBatteryTechnology);
        batteryTemperature = findViewById(R.id.deviceMonitorBatteryTemperature);
        batteryVoltage = findViewById(R.id.deviceMonitorBatteryVoltage);
        batteryCurrent = findViewById(R.id.deviceMonitorBatteryCurrent);
        batteryAverageCurrent = findViewById(R.id.deviceMonitorBatteryAverageCurrent);
        batteryChargeCounter = findViewById(R.id.deviceMonitorBatteryChargeCounter);
        batteryHealth = findViewById(R.id.deviceMonitorBatteryHealth);
        batteryFullChargeCapacity = findViewById(R.id.deviceMonitorBatteryFullChargeCapacity);
        batteryDesignCapacity = findViewById(R.id.deviceMonitorBatteryDesignCapacity);
        batteryCycleCount = findViewById(R.id.deviceMonitorBatteryCycleCount);
        batteryPower = findViewById(R.id.deviceMonitorBatteryPower);
        batteryMaxChargingCurrent = findViewById(R.id.deviceMonitorBatteryMaxChargingCurrent);
        batteryMaxChargingVoltage = findViewById(R.id.deviceMonitorBatteryMaxChargingVoltage);
        batteryEstimatedTime = findViewById(R.id.deviceMonitorBatteryEstimatedTime);
        screenResolution = findViewById(R.id.deviceMonitorScreenResolution);
        screenRefreshRate = findViewById(R.id.deviceMonitorScreenRefreshRate);
        screenDensity = findViewById(R.id.deviceMonitorScreenDensity);
        screenBrightness = findViewById(R.id.deviceMonitorScreenBrightness);
        screenOrientation = findViewById(R.id.deviceMonitorScreenOrientation);
        storageUsed = findViewById(R.id.deviceMonitorStorageUsed);
        storageAvailable = findViewById(R.id.deviceMonitorStorageAvailable);
        storageTotal = findViewById(R.id.deviceMonitorStorageTotal);
        storageVolumes = findViewById(R.id.deviceMonitorStorageVolumes);
        appStorageData = findViewById(R.id.deviceMonitorAppStorageData);
        appStorageCache = findViewById(R.id.deviceMonitorAppStorageCache);
        appStorageApks = findViewById(R.id.deviceMonitorAppStorageApks);
        appStorageExternal = findViewById(R.id.deviceMonitorAppStorageExternal);
        appStorageTotal = findViewById(R.id.deviceMonitorAppStorageTotal);
        networkConnection = findViewById(R.id.deviceMonitorNetworkConnection);
        networkReceived = findViewById(R.id.deviceMonitorNetworkReceived);
        networkSent = findViewById(R.id.deviceMonitorNetworkSent);
        thermalStatus = findViewById(R.id.deviceMonitorThermalStatus);
        hardwareTemperatures = findViewById(R.id.deviceMonitorHardwareTemperatures);
        powerSaveMode = findViewById(R.id.deviceMonitorPowerSaveMode);
        systemManufacturer = findViewById(R.id.deviceMonitorSystemManufacturer);
        systemBuildToggle = findViewById(R.id.deviceMonitorSystemBuildToggle);
        systemSensorsToggle = findViewById(R.id.deviceMonitorSystemSensorsToggle);
        systemAndroidVersion = findViewById(R.id.deviceMonitorSystemAndroidVersion);
        systemBuildDetails = findViewById(R.id.deviceMonitorSystemBuildDetails);
        systemGraphics = findViewById(R.id.deviceMonitorSystemGraphics);
        systemSecurityPatch = findViewById(R.id.deviceMonitorSystemSecurityPatch);
        systemUptime = findViewById(R.id.deviceMonitorSystemUptime);
        systemSensors = findViewById(R.id.deviceMonitorSystemSensors);
        sensorGroupsContainer = findViewById(R.id.deviceMonitorSensorGroups);
        sensorLiveCount = findViewById(R.id.deviceMonitorSensorLiveCount);
        sensorDetectedCount = findViewById(R.id.deviceMonitorSensorDetectedCount);
        sensorCompassHeading = findViewById(R.id.deviceMonitorSensorCompassHeading);
        sensorCompassDirection = findViewById(R.id.deviceMonitorSensorCompassDirection);
        sensorCompassNeedle = findViewById(R.id.deviceMonitorSensorCompassNeedle);
        updatedAt = findViewById(R.id.deviceMonitorUpdatedAt);
        chartTimeRange = findViewById(R.id.deviceMonitorChartTimeRange);
        cpuChart = findViewById(R.id.deviceMonitorCpuChart);
        memoryChart = findViewById(R.id.deviceMonitorMemoryChart);
        appMemoryChart = findViewById(R.id.deviceMonitorAppMemoryChart);
        javaHeapChart = findViewById(R.id.deviceMonitorJavaHeapChart);
        nativeHeapChart = findViewById(R.id.deviceMonitorNativeHeapChart);
        batteryChart = findViewById(R.id.deviceMonitorBatteryChart);
        batteryTemperatureChart = findViewById(R.id.deviceMonitorBatteryTemperatureChart);
        batteryCurrentChart = findViewById(R.id.deviceMonitorBatteryCurrentChart);
        batteryVoltageChart = findViewById(R.id.deviceMonitorBatteryVoltageChart);
        screenChart = findViewById(R.id.deviceMonitorScreenChart);
        storageChart = findViewById(R.id.deviceMonitorStorageChart);
        appStorageChart = findViewById(R.id.deviceMonitorAppStorageChart);
        networkChart = findViewById(R.id.deviceMonitorNetworkChart);
        thermalChart = findViewById(R.id.deviceMonitorThermalChart);
    }

    private void bindSystemDetailToggles() {
        systemBuildDetails.setVisibility(View.GONE);
        systemSensors.setVisibility(View.GONE);
        systemBuildToggle.setOnClickListener(view -> {
            systemBuildExpanded = !systemBuildExpanded;
            systemBuildDetails.setVisibility(systemBuildExpanded ? View.VISIBLE : View.GONE);
            updateSystemDetailToggleText(systemBuildToggle,
                    getString(R.string.device_monitor_system_build_toggle), systemBuildExpanded);
        });
        systemSensorsToggle.setOnClickListener(view -> {
            if (!systemSensorsToggle.isEnabled()) return;
            systemSensorsExpanded = !systemSensorsExpanded;
            systemSensors.setVisibility(systemSensorsExpanded ? View.VISIBLE : View.GONE);
            if (systemSensorsExpanded) {
                startSensorMonitoring();
            } else {
                stopSensorMonitoring();
            }
            updateSystemSensorToggleText(systemSensors.getTag() instanceof Integer
                    ? (Integer) systemSensors.getTag() : 0);
        });
        updateSystemDetailToggleText(systemBuildToggle,
                getString(R.string.device_monitor_system_build_toggle), false);
    }

    private void updateSystemDetailToggleText(TextView toggle, String title, boolean expanded) {
        toggle.setText(getString(R.string.device_monitor_detail_toggle_text,
                title, getString(expanded
                        ? R.string.device_monitor_hide_details : R.string.device_monitor_show_details)));
    }

    private void updateSystemSensorToggleText(int sensorCount) {
        String count = getResources().getQuantityString(
                R.plurals.device_monitor_sensor_count_plural, sensorCount, sensorCount);
        updateSystemDetailToggleText(systemSensorsToggle, count, systemSensorsExpanded);
    }

    private void updateSystemUptime() {
        if (systemUptime != null) {
            systemUptime.setText(formatUptime(SystemClock.elapsedRealtime()));
        }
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
        systemBuildDetails.setText(getString(R.string.device_monitor_system_build_value,
                buildValue(Build.DEVICE), buildValue(Build.BOARD), buildValue(Build.PRODUCT),
                buildValue(Build.BOOTLOADER), buildValue(Build.ID),
                buildValue(System.getProperty("os.version"))));
        updateGraphicsInformation();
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
        updateSensorInventory();
    }

    private void collectAndRender() {
        long now = System.currentTimeMillis();
        long elapsed = SystemClock.elapsedRealtime();
        CpuUsageReader.Snapshot cpuSnapshot = cpuUsageReader.read(elapsed);
        float systemCpuPercent = cpuSnapshot.totalUsagePercent;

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
        updateSwapInformation(elapsed);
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
        updateHardwareTemperatures(elapsed);
        powerSaveMode.setText(thermal.powerSaveLabel);

        BatteryInfo battery = readBatteryInfo();
        if (battery.level >= 0) {
            batteryLevel.setText(getString(R.string.device_monitor_battery_level_value, battery.level));
        } else {
            batteryLevel.setText(R.string.device_monitor_unavailable);
        }
        batteryState.setText(battery.statusLabel);
        batteryTechnology.setText(battery.technologyLabel);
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
        batteryChargeCounter.setText(battery.chargeCounterMicroampHours > 0
                ? getString(R.string.device_monitor_charge_counter_value,
                        battery.chargeCounterMicroampHours / 1000f)
                : getString(R.string.device_monitor_unavailable));
        batteryHealth.setText(battery.healthLabel);
        setCapacityValue(batteryFullChargeCapacity, battery.fullChargeCapacityMicroampHours);
        setCapacityValue(batteryDesignCapacity, battery.designCapacityMicroampHours);
        batteryCycleCount.setText(battery.cycleCount >= 0L
                ? getResources().getQuantityString(R.plurals.device_monitor_battery_cycle_count_plural,
                        (int) Math.min(Integer.MAX_VALUE, battery.cycleCount), battery.cycleCount)
                : getString(R.string.device_monitor_unavailable));
        batteryPower.setText(Float.isFinite(battery.powerWatts)
                ? getString(R.string.device_monitor_battery_power_value, battery.powerWatts)
                : getString(R.string.device_monitor_unavailable));
        batteryMaxChargingCurrent.setText(battery.maxChargingCurrentMicroamps > 0L
                ? getString(R.string.device_monitor_battery_max_current_value,
                        battery.maxChargingCurrentMicroamps / 1000f)
                : getString(R.string.device_monitor_unavailable));
        batteryMaxChargingVoltage.setText(battery.maxChargingVoltageMicrovolts > 0L
                ? getString(R.string.device_monitor_battery_max_voltage_value,
                        battery.maxChargingVoltageMicrovolts / 1000f)
                : getString(R.string.device_monitor_unavailable));
        batteryEstimatedTime.setText(battery.estimatedTimeMillis > 0L
                ? formatBatteryTime(battery.estimatedTimeMillis, battery.estimatedTimeToFull)
                : getString(R.string.device_monitor_unavailable));

        updateScreenDynamicInformation();
        cpuUsage.setText(Float.isFinite(systemCpuPercent)
                ? getString(R.string.device_monitor_percent_value, systemCpuPercent)
                : getString(R.string.device_monitor_unavailable));
        appCpuUsage.setText(Float.isFinite(appCpuPercent)
                ? getString(R.string.device_monitor_percent_value, appCpuPercent)
                : getString(R.string.device_monitor_unavailable));
        updateCpuCoreUsageInformation(cpuSnapshot.coreUsagePercent);
        updateCpuFrequencyInformation(elapsed);

        float batteryPercent = battery.level >= 0 ? battery.level : Float.NaN;
        float brightnessPercent = readScreenBrightnessPercent();
        float storageUsedPercent = storage.totalBytes > 0L
                ? clampPercent(100f * storage.usedBytes / (float) storage.totalBytes) : Float.NaN;
        float storageAvailablePercent = storage.totalBytes > 0L
                ? clampPercent(100f * storage.availableBytes / (float) storage.totalBytes) : Float.NaN;
        float batteryTemperatureC = battery.temperatureTenthsC >= 0
                ? battery.temperatureTenthsC / 10f : Float.NaN;
        float batteryCurrentMilliamps = battery.currentMicroamps != Integer.MIN_VALUE
                ? battery.currentMicroamps / 1000f : Float.NaN;
        float batteryVoltageMillivolts = battery.voltageMv > 0
                ? battery.voltageMv : Float.NaN;
        samples.add(new Sample(now, systemCpuPercent, appCpuPercent, memoryUsedPercent,
                memoryAvailablePercent, appPssMegabytes,
                javaHeapUsed / (1024f * 1024f), javaHeapMaximum / (1024f * 1024f),
                nativeHeapAllocated / (1024f * 1024f), nativeHeapSize / (1024f * 1024f),
                batteryPercent, batteryTemperatureC, batteryCurrentMilliamps,
                batteryVoltageMillivolts, brightnessPercent,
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

    private void updateSwapInformation(long elapsedRealtime) {
        if (lastSwapScanElapsed >= 0L && elapsedRealtime - lastSwapScanElapsed < 5_000L) {
            if (latestSwapInfoText != null) memorySwapInfo.setText(latestSwapInfoText);
            return;
        }
        lastSwapScanElapsed = elapsedRealtime;
        memorySwapInfo.setText(readSwapInformation());
        latestSwapInfoText = memorySwapInfo.getText().toString();
    }

    private String readSwapInformation() {
        long totalKilobytes = -1L;
        long freeKilobytes = -1L;
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int separator = line.indexOf(':');
                if (separator <= 0) continue;
                String key = line.substring(0, separator).trim();
                if (!"SwapTotal".equals(key) && !"SwapFree".equals(key)) continue;
                String[] parts = line.substring(separator + 1).trim().split("\\s+");
                if (parts.length == 0) continue;
                long value = Long.parseLong(parts[0]);
                if ("SwapTotal".equals(key)) totalKilobytes = value;
                else freeKilobytes = value;
            }
        } catch (IOException | NumberFormatException | SecurityException ignored) {
            return getString(R.string.device_monitor_unavailable);
        }
        StringBuilder result = new StringBuilder();
        if (totalKilobytes < 0L || freeKilobytes < 0L || freeKilobytes > totalKilobytes) {
            appendLine(result, getString(R.string.device_monitor_swap_unavailable));
        } else if (totalKilobytes == 0L) {
            appendLine(result, getString(R.string.device_monitor_swap_not_configured));
        } else {
            long totalBytes = totalKilobytes * 1024L;
            long freeBytes = freeKilobytes * 1024L;
            appendLine(result, getString(R.string.device_monitor_swap_value,
                    formatStorageBytes(totalBytes - freeBytes),
                    formatStorageBytes(freeBytes), formatStorageBytes(totalBytes)));
        }

        File zramDirectory = new File("/sys/block/zram0");
        if (!zramDirectory.exists()) {
            appendLine(result, getString(R.string.device_monitor_zram_not_configured));
        } else {
            String stats = readFirstLine(new File(zramDirectory, "mm_stat"));
            if (stats == null) {
                appendLine(result, getString(R.string.device_monitor_zram_unavailable));
            } else {
                String[] values = stats.trim().split("\\s+");
                if (values.length >= 3) {
                    try {
                        long original = Long.parseLong(values[0]);
                        long compressed = Long.parseLong(values[1]);
                        long memoryUsed = Long.parseLong(values[2]);
                        if (original >= 0L && compressed >= 0L && memoryUsed >= 0L) {
                            appendLine(result, getString(R.string.device_monitor_zram_value,
                                    formatStorageBytes(original),
                                    formatStorageBytes(compressed),
                                    formatStorageBytes(memoryUsed)));
                        } else {
                            appendLine(result, getString(R.string.device_monitor_zram_unavailable));
                        }
                    } catch (NumberFormatException ignored) {
                        appendLine(result, getString(R.string.device_monitor_zram_unavailable));
                    }
                } else {
                    appendLine(result, getString(R.string.device_monitor_zram_unavailable));
                }
            }
        }
        return result.toString();
    }

    private void updateCpuCoreUsageInformation(Map<Integer, Float> currentUsage) {
        if (currentUsage == null || currentUsage.isEmpty()) {
            cpuCoreUsage.setText(R.string.device_monitor_unavailable);
            return;
        }
        StringBuilder text = new StringBuilder();
        for (Map.Entry<Integer, Float> entry : currentUsage.entrySet()) {
            int core = entry.getKey();
            float usage = entry.getValue();
            appendLine(text, Float.isFinite(usage)
                    ? getString(R.string.device_monitor_cpu_core_load_value, core + 1, usage)
                    : getString(R.string.device_monitor_cpu_core_load_unavailable, core + 1));
        }
        cpuCoreUsage.setText(text.length() > 0 ? text.toString()
                : getString(R.string.device_monitor_unavailable));
    }

    private void updateCpuFrequencyInformation(long elapsedRealtime) {
        if (lastCpuFrequencyScanElapsed >= 0L
                && elapsedRealtime - lastCpuFrequencyScanElapsed < 3_000L) {
            if (latestCpuFrequencyText != null) cpuFrequencies.setText(latestCpuFrequencyText);
            return;
        }
        lastCpuFrequencyScanElapsed = elapsedRealtime;
        StringBuilder text = new StringBuilder();
        Map<Integer, CpuFrequencyInfo> policyFrequencies = readCpuPolicyFrequencies();
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        for (int core = 0; core < cores; core++) {
            String base = "/sys/devices/system/cpu/cpu" + core;
            long online = readLongFile(new File(base, "online"));
            if (core > 0 && online == 0L) {
                appendLine(text, getString(R.string.device_monitor_cpu_core_offline, core + 1));
                continue;
            }
            CpuFrequencyInfo policy = policyFrequencies.get(core);
            long current = readFirstPositiveLong(
                    base + "/cpufreq/scaling_cur_freq",
                    base + "/cpufreq/cpuinfo_cur_freq");
            long minimum = readFirstPositiveLong(
                    base + "/cpufreq/cpuinfo_min_freq",
                    base + "/cpufreq/scaling_min_freq");
            long maximum = readFirstPositiveLong(
                    base + "/cpufreq/cpuinfo_max_freq",
                    base + "/cpufreq/scaling_max_freq");
            if (policy != null) {
                if (current <= 0L) current = policy.currentKiloHertz;
                if (minimum <= 0L) minimum = policy.minimumKiloHertz;
                if (maximum <= 0L) maximum = policy.maximumKiloHertz;
            }
            String currentText = current > 0L ? formatCpuFrequency(current)
                    : getString(R.string.device_monitor_unavailable);
            String minimumText = minimum > 0L ? formatCpuFrequency(minimum)
                    : getString(R.string.device_monitor_unavailable);
            String maximumText = maximum > 0L ? formatCpuFrequency(maximum)
                    : getString(R.string.device_monitor_unavailable);
            appendLine(text, getString(R.string.device_monitor_cpu_core_frequency_value,
                    core + 1, currentText, minimumText, maximumText));
        }
        latestCpuFrequencyText = text.length() > 0 ? text.toString()
                : getString(R.string.device_monitor_unavailable);
        cpuFrequencies.setText(latestCpuFrequencyText);
    }


    private Map<Integer, CpuFrequencyInfo> readCpuPolicyFrequencies() {
        Map<Integer, CpuFrequencyInfo> result = new HashMap<>();
        File root = new File("/sys/devices/system/cpu/cpufreq");
        File[] policies;
        try {
            policies = root.listFiles((directory, name) -> name.startsWith("policy"));
        } catch (SecurityException ignored) {
            return result;
        }
        if (policies == null) return result;
        for (File policy : policies) {
            String related = readFirstLine(new File(policy, "related_cpus"));
            if (related == null || related.trim().isEmpty()) {
                related = readFirstLine(new File(policy, "affected_cpus"));
            }
            if (related == null || related.trim().isEmpty()) continue;
            CpuFrequencyInfo info = new CpuFrequencyInfo(
                    readFirstPositiveLong(
                            new File(policy, "scaling_cur_freq").getPath(),
                            new File(policy, "cpuinfo_cur_freq").getPath()),
                    readFirstPositiveLong(
                            new File(policy, "cpuinfo_min_freq").getPath(),
                            new File(policy, "scaling_min_freq").getPath()),
                    readFirstPositiveLong(
                            new File(policy, "cpuinfo_max_freq").getPath(),
                            new File(policy, "scaling_max_freq").getPath()));
            for (int core : parseCpuList(related)) result.putIfAbsent(core, info);
        }
        return result;
    }

    private List<Integer> parseCpuList(String value) {
        ArrayList<Integer> cores = new ArrayList<>();
        for (String token : value.trim().split("\\s+")) {
            if (token.isEmpty()) continue;
            int separator = token.indexOf('-');
            if (separator > 0 && separator < token.length() - 1) {
                try {
                    int first = Integer.parseInt(token.substring(0, separator));
                    int last = Integer.parseInt(token.substring(separator + 1));
                    if (first >= 0 && last >= first && last - first <= 255) {
                        for (int core = first; core <= last; core++) cores.add(core);
                    }
                } catch (NumberFormatException ignored) {
                }
            } else {
                try {
                    int core = Integer.parseInt(token);
                    if (core >= 0) cores.add(core);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return cores;
    }

    private String buildValue(String value) {
        return value == null || value.trim().isEmpty() || "unknown".equalsIgnoreCase(value)
                ? getString(R.string.device_monitor_unavailable) : value;
    }

    private void updateGraphicsInformation() {
        String glVersion = getString(R.string.device_monitor_unavailable);
        ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (manager != null && manager.getDeviceConfigurationInfo() != null) {
            String reported = manager.getDeviceConfigurationInfo().getGlEsVersion();
            if (reported != null && !reported.trim().isEmpty()) glVersion = reported;
        }

        String vulkanVersion = getString(R.string.device_monitor_unavailable);
        try {
            for (android.content.pm.FeatureInfo feature : getPackageManager().getSystemAvailableFeatures()) {
                if (feature != null
                        && PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(feature.name)
                        && feature.version > 0) {
                    int version = feature.version;
                    int major = version >>> 22;
                    int minor = (version >>> 12) & 0x3ff;
                    int patch = version & 0xfff;
                    vulkanVersion = major + "." + minor + "." + patch;
                    break;
                }
            }
        } catch (RuntimeException ignored) {
        }
        systemGraphics.setText(getString(R.string.device_monitor_graphics_value,
                glVersion, vulkanVersion));
    }

    private long readFirstPositiveLong(String... paths) {
        for (String path : paths) {
            long value = readLongFile(new File(path));
            if (value > 0L) return value;
        }
        return -1L;
    }

    private String formatCpuFrequency(long kiloHertz) {
        if (kiloHertz >= 1_000_000L) {
            return getString(R.string.device_monitor_cpu_frequency_ghz,
                    kiloHertz / 1_000_000f);
        }
        return getString(R.string.device_monitor_cpu_frequency_mhz,
                kiloHertz / 1000f);
    }

    private String formatSensorNumber(float value) {
        NumberFormat format = NumberFormat.getNumberInstance();
        format.setMaximumFractionDigits(3);
        format.setMinimumFractionDigits(0);
        return format.format(value);
    }

    private void updateSensorInventory() {
        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        stopSensorMonitoring();
        systemSensorsExpanded = false;
        systemSensors.setVisibility(View.GONE);
        sensorGroupsContainer.removeAllViews();
        sensorValueViews.clear();
        sensorStatusViews.clear();
        sensorAxisContainers.clear();
        sensorAxisViews.clear();
        monitoredSensors.clear();
        registeredSensorIds.clear();
        activeSensorIds.clear();
        lastSensorEventElapsed.clear();
        updateSensorLiveCount();
        systemSensorsToggle.setEnabled(true);
        if (sensorManager == null) {
            systemSensorsToggle.setText(R.string.device_monitor_unavailable);
            systemSensorsToggle.setEnabled(false);
            sensorDetectedCount.setText(R.string.device_monitor_unavailable);
            return;
        }

        List<Sensor> sensors;
        try {
            sensors = new ArrayList<>(sensorManager.getSensorList(Sensor.TYPE_ALL));
            sensors.sort(Comparator.comparing(Sensor::getName, String.CASE_INSENSITIVE_ORDER));
        } catch (RuntimeException ignored) {
            systemSensorsToggle.setText(R.string.device_monitor_unavailable);
            systemSensorsToggle.setEnabled(false);
            sensorDetectedCount.setText(R.string.device_monitor_unavailable);
            return;
        }
        if (sensors.isEmpty()) {
            systemSensorsToggle.setText(R.string.device_monitor_sensors_none);
            systemSensorsToggle.setEnabled(false);
            systemSensors.setTag(0);
            sensorDetectedCount.setText(getString(
                    R.string.device_monitor_sensor_count_value, 0));
            updateSensorLiveCount();
            updateSystemSensorToggleText(0);
            return;
        }

        Map<Integer, List<Sensor>> groupedSensors = new LinkedHashMap<>();
        groupedSensors.put(R.string.device_monitor_sensor_group_motion, new ArrayList<>());
        groupedSensors.put(R.string.device_monitor_sensor_group_orientation, new ArrayList<>());
        groupedSensors.put(R.string.device_monitor_sensor_group_environment, new ArrayList<>());
        groupedSensors.put(R.string.device_monitor_sensor_group_other, new ArrayList<>());
        for (Sensor sensor : sensors) {
            groupedSensors.get(sensorGroupTitle(sensor)).add(sensor);
        }

        for (Map.Entry<Integer, List<Sensor>> entry : groupedSensors.entrySet()) {
            if (entry.getValue().isEmpty()) continue;
            View groupView = getLayoutInflater().inflate(
                    R.layout.item_device_monitor_sensor_group, sensorGroupsContainer, false);
            TextView groupTitle = groupView.findViewById(R.id.deviceMonitorSensorGroupTitle);
            LinearLayout groupItems = groupView.findViewById(R.id.deviceMonitorSensorGroupItems);
            groupTitle.setText(entry.getKey());
            for (Sensor sensor : entry.getValue()) {
                addSensorRow(sensor, groupItems);
            }
            sensorGroupsContainer.addView(groupView);
        }

        systemSensors.setTag(sensors.size());
        sensorDetectedCount.setText(getString(
                R.string.device_monitor_sensor_count_value, sensors.size()));
        updateSensorLiveCount();
        updateSystemSensorToggleText(sensors.size());
    }

    private int sensorGroupTitle(Sensor sensor) {
        switch (sensor.getType()) {
            case Sensor.TYPE_ACCELEROMETER:
            case Sensor.TYPE_GYROSCOPE:
            case Sensor.TYPE_GYROSCOPE_UNCALIBRATED:
            case Sensor.TYPE_LINEAR_ACCELERATION:
            case Sensor.TYPE_GRAVITY:
            case Sensor.TYPE_SIGNIFICANT_MOTION:
            case Sensor.TYPE_STEP_DETECTOR:
            case Sensor.TYPE_STEP_COUNTER:
            case Sensor.TYPE_STATIONARY_DETECT:
            case Sensor.TYPE_MOTION_DETECT:
                return R.string.device_monitor_sensor_group_motion;
            case Sensor.TYPE_MAGNETIC_FIELD:
            case Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED:
            case Sensor.TYPE_ORIENTATION:
            case Sensor.TYPE_ROTATION_VECTOR:
            case Sensor.TYPE_GAME_ROTATION_VECTOR:
            case Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR:
                return R.string.device_monitor_sensor_group_orientation;
            case Sensor.TYPE_LIGHT:
            case Sensor.TYPE_PRESSURE:
            case Sensor.TYPE_PROXIMITY:
            case Sensor.TYPE_AMBIENT_TEMPERATURE:
            case Sensor.TYPE_TEMPERATURE:
            case Sensor.TYPE_RELATIVE_HUMIDITY:
                return R.string.device_monitor_sensor_group_environment;
            default:
                return R.string.device_monitor_sensor_group_other;
        }
    }

    private void addSensorRow(Sensor sensor, LinearLayout parent) {
        View row = getLayoutInflater().inflate(
                R.layout.item_device_monitor_sensor, parent, false);
        int sensorId = sensor.getId();
        TextView nameView = row.findViewById(R.id.deviceMonitorSensorName);
        TextView valueView = row.findViewById(R.id.deviceMonitorSensorValue);
        TextView statusView = row.findViewById(R.id.deviceMonitorSensorStatus);
        TextView metadataView = row.findViewById(R.id.deviceMonitorSensorMetadata);
        TextView rangeView = row.findViewById(R.id.deviceMonitorSensorRange);
        View axesContainer = row.findViewById(R.id.deviceMonitorSensorAxes);
        TextView[] axes = new TextView[]{
                row.findViewById(R.id.deviceMonitorSensorAxisX),
                row.findViewById(R.id.deviceMonitorSensorAxisY),
                row.findViewById(R.id.deviceMonitorSensorAxisZ)
        };

        nameView.setText(sensor.getName());
        valueView.setText(R.string.device_monitor_sensor_not_started);
        statusView.setText(R.string.device_monitor_sensor_ready);
        String vendor = sensor.getVendor();
        if (vendor == null || vendor.trim().isEmpty()) {
            vendor = getString(R.string.device_monitor_unavailable);
        }
        metadataView.setText(getString(R.string.device_monitor_sensor_metadata,
                vendor, sensor.getStringType()));
        rangeView.setText(getString(R.string.device_monitor_sensor_range_value,
                formatSensorNumber(sensor.getMaximumRange()),
                formatSensorNumber(sensor.getResolution())));

        parent.addView(row);
        sensorValueViews.put(sensorId, valueView);
        sensorStatusViews.put(sensorId, statusView);
        sensorAxisContainers.put(sensorId, axesContainer);
        sensorAxisViews.put(sensorId, axes);
        monitoredSensors.add(sensor);
    }

    private void updateSensorLiveCount() {
        if (sensorLiveCount == null) return;
        int total = monitoredSensors.size();
        int active = activeSensorIds.size();
        sensorLiveCount.setText(getString(
                R.string.device_monitor_sensor_live_summary, active, total));
    }

    private void updateSensorRow(Sensor sensor, float[] values, String reading) {
        int sensorId = sensor.getId();
        TextView valueView = sensorValueViews.get(sensorId);
        View axesContainer = sensorAxisContainers.get(sensorId);
        TextView[] axes = sensorAxisViews.get(sensorId);
        if (valueView == null || axesContainer == null || axes == null) return;
        boolean hasFiniteValues = values.length >= 3;
        for (float value : values) hasFiniteValues &= Float.isFinite(value);
        if (hasFiniteValues && isThreeAxisSensor(sensor.getType())) {
            valueView.setVisibility(View.GONE);
            axesContainer.setVisibility(View.VISIBLE);
            String unit = sensorUnit(sensor.getType());
            String[] labels = new String[]{
                    getString(R.string.device_monitor_sensor_axis_x),
                    getString(R.string.device_monitor_sensor_axis_y),
                    getString(R.string.device_monitor_sensor_axis_z)
            };
            for (int i = 0; i < 3; i++) {
                axes[i].setText(getString(R.string.device_monitor_sensor_axis_value,
                        labels[i], formatSensorNumber(values[i]), unit));
            }
        } else {
            axesContainer.setVisibility(View.GONE);
            valueView.setVisibility(View.VISIBLE);
            valueView.setText(reading);
        }
    }

    private boolean isThreeAxisSensor(int type) {
        switch (type) {
            case Sensor.TYPE_ACCELEROMETER:
            case Sensor.TYPE_GYROSCOPE:
            case Sensor.TYPE_GYROSCOPE_UNCALIBRATED:
            case Sensor.TYPE_MAGNETIC_FIELD:
            case Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED:
            case Sensor.TYPE_LINEAR_ACCELERATION:
            case Sensor.TYPE_GRAVITY:
                return true;
            default:
                return false;
        }
    }

    private void updateCompass(Sensor sensor, float[] values) {
        if (sensor == null || values == null) return;
        for (float value : values) {
            if (!Float.isFinite(value)) return;
        }
        boolean hasHeading = false;
        if ((sensor.getType() == Sensor.TYPE_ROTATION_VECTOR
                || sensor.getType() == Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
                && values.length >= 3) {
            try {
                SensorManager.getRotationMatrixFromVector(compassRotationMatrix, values);
                hasHeading = true;
            } catch (RuntimeException ignored) {
                hasHeading = false;
            }
        } else if (sensor.getType() == Sensor.TYPE_ORIENTATION && values.length > 0) {
            float degrees = (values[0] + 360f) % 360f;
            sensorCompassHeading.setText(getString(R.string.device_monitor_sensor_compass_degrees,
                    formatSensorNumber(degrees)));
            sensorCompassDirection.setText(compassDirection(degrees));
            sensorCompassNeedle.setRotation(-degrees);
            return;
        } else if (sensor.getType() == Sensor.TYPE_ACCELEROMETER) {
            latestAcceleration = values.clone();
            hasHeading = latestMagneticField != null && SensorManager.getRotationMatrix(
                    compassRotationMatrix, null, latestAcceleration, latestMagneticField);
        } else if ((sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD
                || sensor.getType() == Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED)
                && values.length >= 3) {
            latestMagneticField = new float[]{values[0], values[1], values[2]};
            hasHeading = latestAcceleration != null && SensorManager.getRotationMatrix(
                    compassRotationMatrix, null, latestAcceleration, latestMagneticField);
        }
        if (!hasHeading || !remapCompassForDisplay()) return;
        SensorManager.getOrientation(compassDisplayRotationMatrix, compassOrientation);
        float degrees = (float) Math.toDegrees(compassOrientation[0]);
        degrees = (degrees + 360f) % 360f;
        sensorCompassHeading.setText(getString(R.string.device_monitor_sensor_compass_degrees,
                formatSensorNumber(degrees)));
        sensorCompassDirection.setText(compassDirection(degrees));
        sensorCompassNeedle.setRotation(-degrees);
    }

    private boolean remapCompassForDisplay() {
        Display display = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? getDisplay() : getWindowManager().getDefaultDisplay();
        int rotation = display == null ? Surface.ROTATION_0 : display.getRotation();
        int axisX = SensorManager.AXIS_X;
        int axisY = SensorManager.AXIS_Y;
        switch (rotation) {
            case Surface.ROTATION_90:
                axisX = SensorManager.AXIS_Y;
                axisY = SensorManager.AXIS_MINUS_X;
                break;
            case Surface.ROTATION_180:
                axisX = SensorManager.AXIS_MINUS_X;
                axisY = SensorManager.AXIS_MINUS_Y;
                break;
            case Surface.ROTATION_270:
                axisX = SensorManager.AXIS_MINUS_Y;
                axisY = SensorManager.AXIS_X;
                break;
            default:
                break;
        }
        return SensorManager.remapCoordinateSystem(compassRotationMatrix,
                axisX, axisY, compassDisplayRotationMatrix);
    }

    private String compassDirection(float degrees) {
        int direction = Math.round(degrees / 45f) % 8;
        switch (direction) {
            case 0: return getString(R.string.device_monitor_compass_north);
            case 1: return getString(R.string.device_monitor_compass_north_east);
            case 2: return getString(R.string.device_monitor_compass_east);
            case 3: return getString(R.string.device_monitor_compass_south_east);
            case 4: return getString(R.string.device_monitor_compass_south);
            case 5: return getString(R.string.device_monitor_compass_south_west);
            case 6: return getString(R.string.device_monitor_compass_west);
            default: return getString(R.string.device_monitor_compass_north_west);
        }
    }

    private boolean isOneShotSensor(Sensor sensor) {
        return sensor.getReportingMode() == Sensor.REPORTING_MODE_ONE_SHOT;
    }

    private void startSensorMonitoring() {
        if (!activityResumed || !systemSensorsExpanded || sensorMonitoringActive
                || sensorManager == null) return;
        sensorMonitoringActive = true;
        sensorMonitoringStartElapsed = SystemClock.elapsedRealtime();
        activeSensorIds.clear();
        registeredSensorIds.clear();
        lastSensorEventElapsed.clear();
        latestAcceleration = null;
        latestMagneticField = null;
        sensorCompassHeading.setText(R.string.device_monitor_unavailable);
        sensorCompassDirection.setText(R.string.device_monitor_sensor_compass_waiting);
        sensorCompassNeedle.setRotation(0f);
        for (Sensor sensor : monitoredSensors) {
            int sensorId = sensor.getId();
            TextView valueView = sensorValueViews.get(sensorId);
            TextView statusView = sensorStatusViews.get(sensorId);
            if (valueView == null || statusView == null) continue;
            valueView.setVisibility(View.VISIBLE);
            valueView.setText(R.string.device_monitor_sensor_no_value);
            View axes = sensorAxisContainers.get(sensorId);
            if (axes != null) axes.setVisibility(View.GONE);
            if (isOneShotSensor(sensor)) {
                valueView.setText(R.string.device_monitor_sensor_waiting_for_trigger);
                statusView.setText(R.string.device_monitor_sensor_armed);
                TriggerEventListener triggerListener = new TriggerEventListener() {
                    @Override
                    public void onTrigger(TriggerEvent event) {
                        if (event == null || event.values == null || event.sensor == null) return;
                        final float[] values = event.values.clone();
                        final String reading = formatSensorReading(event.sensor, values);
                        handler.post(() -> {
                            TextView target = sensorValueViews.get(sensorId);
                            TextView targetStatus = sensorStatusViews.get(sensorId);
                            if (target != null && targetStatus != null && systemSensorsExpanded
                                    && activityResumed && !activityDestroyed) {
                                target.setVisibility(View.VISIBLE);
                                target.setText(getString(
                                        R.string.device_monitor_sensor_last_event, reading));
                                targetStatus.setText(R.string.device_monitor_sensor_event_received);
                                if (activeSensorIds.add(sensorId)) updateSensorLiveCount();
                                if (sensorMonitoringActive) armOneShotSensor(sensor, this, target);
                            }
                        });
                    }
                };
                sensorTriggerListeners.put(sensorId, triggerListener);
                triggerSensors.put(sensorId, sensor);
                if (armOneShotSensor(sensor, triggerListener, valueView)) {
                    registeredSensorIds.add(sensorId);
                } else {
                    statusView.setText(R.string.device_monitor_sensor_unavailable);
                }
                continue;
            }

            statusView.setText(sensor.getReportingMode() == Sensor.REPORTING_MODE_SPECIAL_TRIGGER
                    ? R.string.device_monitor_sensor_armed
                    : R.string.device_monitor_sensor_listening);
            if (sensor.getReportingMode() == Sensor.REPORTING_MODE_SPECIAL_TRIGGER) {
                valueView.setText(R.string.device_monitor_sensor_waiting_for_trigger);
            }
            boolean registered;
            try {
                registered = sensorManager.registerListener(sensorEventListener, sensor,
                        SensorManager.SENSOR_DELAY_UI, handler);
            } catch (RuntimeException ignored) {
                registered = false;
            }
            if (registered) {
                registeredSensorIds.add(sensorId);
            } else {
                statusView.setText(R.string.device_monitor_sensor_unavailable);
                valueView.setText(R.string.device_monitor_sensor_unavailable);
            }
        }
        updateSensorLiveCount();
        handler.removeCallbacks(sensorStatusTicker);
        handler.postDelayed(sensorStatusTicker, 8_000L);
    }

    private boolean armOneShotSensor(Sensor sensor, TriggerEventListener listener,
                                     TextView valueView) {
        try {
            boolean armed = sensorManager.requestTriggerSensor(listener, sensor);
            if (!armed && valueView != null) {
                valueView.setText(R.string.device_monitor_sensor_unavailable);
            }
            return armed;
        } catch (RuntimeException ignored) {
            if (valueView != null) {
                valueView.setText(R.string.device_monitor_sensor_unavailable);
            }
            return false;
        }
    }

    private void stopSensorMonitoring() {
        handler.removeCallbacks(sensorStatusTicker);
        if (sensorManager != null && sensorMonitoringActive) {
            try {
                sensorManager.unregisterListener(sensorEventListener);
            } catch (RuntimeException ignored) {
            }
            for (Map.Entry<Integer, TriggerEventListener> entry
                    : sensorTriggerListeners.entrySet()) {
                Sensor sensor = triggerSensors.get(entry.getKey());
                if (sensor == null) continue;
                try {
                    sensorManager.cancelTriggerSensor(entry.getValue(), sensor);
                } catch (RuntimeException ignored) {
                }
            }
        }
        sensorTriggerListeners.clear();
        triggerSensors.clear();
        registeredSensorIds.clear();
        activeSensorIds.clear();
        lastSensorEventElapsed.clear();
        sensorMonitoringActive = false;
        updateSensorLiveCount();
    }

    private String formatSensorReading(Sensor sensor, float[] values) {
        if (values.length == 0) return getString(R.string.device_monitor_sensor_unavailable);
        StringBuilder formatted = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (!Float.isFinite(values[i])) return getString(R.string.device_monitor_sensor_unavailable);
            if (i > 0) formatted.append(" · ");
            formatted.append(formatSensorNumber(values[i]));
        }
        String unit = sensorUnit(sensor.getType());
        return unit.isEmpty() ? formatted.toString() : formatted + " " + unit;
    }

    private String sensorUnit(int type) {
        switch (type) {
            case Sensor.TYPE_ACCELEROMETER:
            case Sensor.TYPE_GRAVITY:
            case Sensor.TYPE_LINEAR_ACCELERATION:
                return getString(R.string.device_monitor_sensor_unit_acceleration);
            case Sensor.TYPE_GYROSCOPE:
            case Sensor.TYPE_GYROSCOPE_UNCALIBRATED:
                return getString(R.string.device_monitor_sensor_unit_angular_speed);
            case Sensor.TYPE_MAGNETIC_FIELD:
            case Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED:
                return getString(R.string.device_monitor_sensor_unit_magnetic_field);
            case Sensor.TYPE_LIGHT:
                return getString(R.string.device_monitor_sensor_unit_illuminance);
            case Sensor.TYPE_PRESSURE:
                return getString(R.string.device_monitor_sensor_unit_pressure);
            case Sensor.TYPE_PROXIMITY:
                return getString(R.string.device_monitor_sensor_unit_distance);
            case Sensor.TYPE_AMBIENT_TEMPERATURE:
            case Sensor.TYPE_TEMPERATURE:
                return getString(R.string.device_monitor_sensor_unit_temperature);
            case Sensor.TYPE_RELATIVE_HUMIDITY:
                return getString(R.string.device_monitor_sensor_unit_percent);
            case Sensor.TYPE_HEART_RATE:
                return getString(R.string.device_monitor_sensor_unit_heart_rate);
            case Sensor.TYPE_ORIENTATION:
                return getString(R.string.device_monitor_sensor_unit_degrees);
            case Sensor.TYPE_STEP_DETECTOR:
                return getString(R.string.device_monitor_sensor_unit_step_event);
            case Sensor.TYPE_STEP_COUNTER:
                return getString(R.string.device_monitor_sensor_unit_steps);
            default:
                return "";
        }
    }

    private void updateHardwareTemperatures(long elapsedRealtime) {
        if (lastThermalSensorScanElapsed >= 0L
                && elapsedRealtime - lastThermalSensorScanElapsed < 5_000L) {
            if (latestThermalSensorText != null) hardwareTemperatures.setText(latestThermalSensorText);
            return;
        }
        lastThermalSensorScanElapsed = elapsedRealtime;
        StringBuilder text = new StringBuilder();
        File thermalRoot = new File("/sys/class/thermal");
        File[] zones;
        try {
            zones = thermalRoot.listFiles((dir, name) -> name.startsWith("thermal_zone"));
        } catch (SecurityException ignored) {
            zones = null;
        }
        if (zones != null) {
            for (File zone : zones) {
                String type = readFirstLine(new File(zone, "type"));
                if (isNonTemperatureSource(type)) continue;
                Float celsius = normalizeTemperature(readLongFile(new File(zone, "temp")));
                if (celsius == null) continue;
                String label = type == null || type.trim().isEmpty()
                        ? zone.getName() : type;
                appendLine(text, getString(R.string.device_monitor_hardware_temperature_entry,
                        label, celsius));
            }
        }
        if (text.length() == 0) {
            File hwmonRoot = new File("/sys/class/hwmon");
            File[] devices;
            try {
                devices = hwmonRoot.listFiles((dir, name) -> name.startsWith("hwmon"));
            } catch (SecurityException ignored) {
                devices = null;
            }
            if (devices != null) {
                for (File device : devices) {
                    String deviceName = readFirstLine(new File(device, "name"));
                    for (int index = 1; index <= 10; index++) {
                        String inputName = "temp" + index + "_input";
                        Float celsius = normalizeTemperature(readLongFile(new File(device, inputName)));
                        if (celsius == null) continue;
                        String label = readFirstLine(new File(device, "temp" + index + "_label"));
                        if (label == null || label.trim().isEmpty()) label = deviceName;
                        if (label == null || label.trim().isEmpty()) {
                            label = device.getName() + " " + index;
                        }
                        appendLine(text, getString(R.string.device_monitor_hardware_temperature_entry,
                                label, celsius));
                    }
                }
            }
        }
        latestThermalSensorText = text.length() > 0 ? text.toString()
                : getString(R.string.device_monitor_hardware_temperature_unavailable);
        hardwareTemperatures.setText(latestThermalSensorText);
    }

    private boolean isNonTemperatureSource(String type) {
        if (type == null) return false;
        String normalized = type.toLowerCase(Locale.ROOT);
        return normalized.contains("socd") || normalized.contains("ibat")
                || normalized.contains("vbat") || normalized.contains("vph")
                || normalized.contains("bcl") || normalized.contains("-lvl");
    }

    private Float normalizeTemperature(long raw) {
        if (raw == Long.MIN_VALUE || raw == -1L || raw == 0L) return null;
        double value;
        if (raw > 1_500_000L && raw <= 20_000_000L) {
            value = raw / 100_000d;
        } else if (raw >= 15_000L && raw <= 200_000L) {
            value = raw / 1000d;
        } else if (raw >= 150L && raw <= 2_000L) {
            value = raw / 10d;
        } else if (raw >= 15L && raw <= 150L) {
            value = raw;
        } else {
            return null;
        }
        return value >= -50d && value <= 150d ? (float) value : null;
    }

    private void appendLine(StringBuilder text, String line) {
        if (text.length() > 0) text.append('\n');
        text.append(line);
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
        int status = -1;
        if (batteryIntent != null) {
            int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            result.level = level >= 0 && scale > 0 ? Math.round(100f * level / scale) : -1;
            result.temperatureTenthsC = batteryIntent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            result.voltageMv = batteryIntent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
            status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            result.statusLabel = getBatteryStatusLabel(status,
                    batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0));
            result.healthLabel = getBatteryHealthLabel(
                    batteryIntent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1));
            String technology = batteryIntent.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY);
            result.technologyLabel = technology == null || technology.trim().isEmpty()
                    ? getString(R.string.device_monitor_unavailable) : technology;
            result.maxChargingCurrentMicroamps = positiveExtra(batteryIntent, "max_charging_current");
            result.maxChargingVoltageMicrovolts = positiveExtra(batteryIntent, "max_charging_voltage");
        } else {
            result.statusLabel = getString(R.string.device_monitor_unavailable);
            result.healthLabel = getString(R.string.device_monitor_unavailable);
            result.technologyLabel = getString(R.string.device_monitor_unavailable);
        }

        BatteryManager batteryManager = (BatteryManager) getSystemService(BATTERY_SERVICE);
        BatteryPowerSupplyInfo powerSupply = readBatteryPowerSupplyInfo();
        result.currentMicroamps = readBatteryCurrentProperty(batteryManager,
                BatteryManager.BATTERY_PROPERTY_CURRENT_NOW, powerSupply.currentNowMicroamps);
        result.averageCurrentMicroamps = readBatteryCurrentProperty(batteryManager,
                BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE,
                powerSupply.averageCurrentMicroamps);
        result.currentMicroamps = normalizeBatteryCurrent(result.currentMicroamps, status);
        result.averageCurrentMicroamps = normalizeBatteryCurrent(
                result.averageCurrentMicroamps, status);
        result.chargeCounterMicroampHours = readChargeCounter(
                batteryManager, powerSupply.chargeCounterMicroampHours);
        result.fullChargeCapacityMicroampHours = powerSupply.fullChargeCapacityMicroampHours;
        result.designCapacityMicroampHours = powerSupply.designCapacityMicroampHours;
        result.cycleCount = powerSupply.cycleCount;

        if (result.voltageMv > 0 && result.currentMicroamps != Integer.MIN_VALUE) {
            result.powerWatts = (float) (Math.abs((double) result.currentMicroamps)
                    * result.voltageMv / 1_000_000_000d);
        }

        if (status == BatteryManager.BATTERY_STATUS_CHARGING && batteryManager != null) {
            try {
                result.estimatedTimeMillis = batteryManager.computeChargeTimeRemaining();
                result.estimatedTimeToFull = true;
            } catch (RuntimeException ignored) {
                result.estimatedTimeMillis = -1L;
            }
        } else if (status == BatteryManager.BATTERY_STATUS_DISCHARGING
                && result.chargeCounterMicroampHours > 0L) {
            long current = result.averageCurrentMicroamps != Integer.MIN_VALUE
                    && result.averageCurrentMicroamps != 0
                    ? Math.abs((long) result.averageCurrentMicroamps)
                    : result.currentMicroamps == Integer.MIN_VALUE ? 0L
                    : Math.abs((long) result.currentMicroamps);
            if (current > 0L) {
                result.estimatedTimeMillis = result.chargeCounterMicroampHours
                        * 3_600_000L / current;
                result.estimatedTimeToFull = false;
            }
        }
        return result;
    }

    private int readBatteryCurrentProperty(BatteryManager manager, int property, long sysfsValue) {
        if (sysfsValue != -1L && sysfsValue != 0L
                && sysfsValue >= Integer.MIN_VALUE + 1L && sysfsValue <= Integer.MAX_VALUE) {
            return (int) sysfsValue;
        }
        if (manager == null) return Integer.MIN_VALUE;
        int value = readBatteryProperty(manager, property, false);
        return value == 0 ? Integer.MIN_VALUE : value;
    }

    private int normalizeBatteryCurrent(int currentMicroamps, int status) {
        if (currentMicroamps == Integer.MIN_VALUE || currentMicroamps == 0) {
            return currentMicroamps;
        }
        if (status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL) {
            return (int) Math.abs((long) currentMicroamps);
        }
        if (status == BatteryManager.BATTERY_STATUS_DISCHARGING) {
            return (int) -Math.abs((long) currentMicroamps);
        }
        return currentMicroamps;
    }

    private long positiveExtra(Intent intent, String key) {
        long value = intent.getIntExtra(key, -1);
        return value > 0L ? value : -1L;
    }

    private int readBatteryProperty(BatteryManager manager, int property, boolean requirePositive) {
        try {
            int value = manager.getIntProperty(property);
            if (value == Integer.MIN_VALUE || (requirePositive && value <= 0)) {
                return Integer.MIN_VALUE;
            }
            return value;
        } catch (RuntimeException ignored) {
            return Integer.MIN_VALUE;
        }
    }

    private long readChargeCounter(BatteryManager batteryManager, long sysfsValue) {
        if (sysfsValue > 0L) return sysfsValue;
        if (batteryManager != null) {
            int property = readBatteryProperty(batteryManager,
                    BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER, true);
            if (property > 0) return property;
        }
        return -1L;
    }

    private BatteryPowerSupplyInfo readBatteryPowerSupplyInfo() {
        File root = new File("/sys/class/power_supply");
        File[] supplies;
        try {
            supplies = root.listFiles();
        } catch (SecurityException ignored) {
            return new BatteryPowerSupplyInfo();
        }
        if (supplies == null) return new BatteryPowerSupplyInfo();

        ArrayList<File> batteries = new ArrayList<>();
        try {
            for (File supply : supplies) {
                if (!supply.isDirectory()) continue;
                String name = supply.getName().toLowerCase(Locale.ROOT);
                String type = readFirstLine(new File(supply, "type"));
                if ("battery".equalsIgnoreCase(type) || name.contains("battery") || "bms".equals(name)) {
                    batteries.add(supply);
                }
            }
            batteries.sort((first, second) -> {
                int firstRank = first.getName().equalsIgnoreCase("battery") ? 0 : 1;
                int secondRank = second.getName().equalsIgnoreCase("battery") ? 0 : 1;
                return Integer.compare(firstRank, secondRank);
            });
        } catch (SecurityException ignored) {
            return new BatteryPowerSupplyInfo();
        }

        return new BatteryPowerSupplyInfo(
                readFirstPositiveBatteryMetric(batteries,
                        "charge_counter", "charge_counter_uah", "charge_now"),
                readFirstNonZeroBatteryMetric(batteries, "current_now"),
                readFirstNonZeroBatteryMetric(batteries, "current_avg"),
                readFirstPositiveBatteryMetric(batteries,
                        "charge_full", "charge_full_uah", "full_charge_capacity"),
                readFirstPositiveBatteryMetric(batteries,
                        "charge_full_design", "charge_full_design_uah", "full_charge_design"),
                readFirstNonNegativeBatteryMetric(batteries, "cycle_count"));
    }

    private long readFirstPositiveBatteryMetric(List<File> supplies, String... attributes) {
        for (File supply : supplies) {
            for (String attribute : attributes) {
                long value = readLongFile(new File(supply, attribute));
                if (value > 0L) return value;
            }
        }
        return -1L;
    }

    private long readFirstNonZeroBatteryMetric(List<File> supplies, String... attributes) {
        for (File supply : supplies) {
            for (String attribute : attributes) {
                long value = readLongFile(new File(supply, attribute));
                if (value != -1L && value != 0L && value != Long.MIN_VALUE) return value;
            }
        }
        return -1L;
    }

    private long readFirstNonNegativeBatteryMetric(List<File> supplies, String... attributes) {
        boolean zeroFound = false;
        for (File supply : supplies) {
            for (String attribute : attributes) {
                long value = readLongFile(new File(supply, attribute));
                if (value > 0L) return value;
                if (value == 0L) zeroFound = true;
            }
        }
        return zeroFound ? 0L : -1L;
    }

    private String readFirstLine(File file) {
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            return line == null ? null : line.trim();
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    private long readLongFile(File file) {
        String value = readFirstLine(file);
        if (value == null) return -1L;
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private void setCapacityValue(TextView view, long microampHours) {
        view.setText(microampHours > 0L
                ? getString(R.string.device_monitor_battery_capacity_value,
                        microampHours / 1000f)
                : getString(R.string.device_monitor_unavailable));
    }

    private String formatBatteryTime(long millis, boolean toFull) {
        if (millis <= 0L) return getString(R.string.device_monitor_unavailable);
        long totalMinutes = Math.max(1L, millis / 60_000L);
        long hours = totalMinutes / 60L;
        long minutes = totalMinutes % 60L;
        return toFull
                ? getString(R.string.device_monitor_battery_time_to_full_value, hours, minutes)
                : getString(R.string.device_monitor_battery_time_remaining_value, hours, minutes);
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
        return new AppStorageInfo(dataBytes, cacheBytes, apkBytes, externalBytes, totalBytes, readAdditionalStorageVolumes());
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
        long total = 0L;
        File[][] directories = {getExternalFilesDirs(null), getExternalCacheDirs()};
        for (File[] group : directories) {
            if (group == null) return -1L;
            for (File directory : group) {
                if (directory == null) return -1L;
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

    private List<StorageVolumeInfo> readAdditionalStorageVolumes() {
        StorageManager manager = (StorageManager) getSystemService(STORAGE_SERVICE);
        if (manager == null) return null;
        LinkedHashMap<String, StorageVolumeInfo> results = new LinkedHashMap<>();
        File[] appDirectories = getExternalFilesDirs(null);
        for (StorageVolume volume : manager.getStorageVolumes()) {
            String state = volume.getState();
            if (!Environment.MEDIA_MOUNTED.equals(state)
                    && !Environment.MEDIA_MOUNTED_READ_ONLY.equals(state)) continue;
            if (volume.isPrimary() && volume.isEmulated() && volume.getUuid() == null) continue;

            File directory = null;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                directory = volume.getDirectory();
            }
            if (directory == null && appDirectories != null) {
                for (File candidate : appDirectories) {
                    if (candidate == null) continue;
                    try {
                        StorageVolume candidateVolume = manager.getStorageVolume(candidate);
                        if (candidateVolume != null && candidateVolume.equals(volume)) {
                            directory = candidate;
                            break;
                        }
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            String key = volume.getUuid();
            if (directory != null && (key == null || key.trim().isEmpty())) {
                key = directory.getAbsolutePath();
            }
            String label;
            try {
                label = volume.getDescription(this);
            } catch (RuntimeException ignored) {
                label = null;
            }
            if (label == null || label.trim().isEmpty()) {
                label = directory == null ? getString(R.string.device_monitor_storage_title)
                        : directory.getName();
            }
            if (key == null || key.trim().isEmpty()) key = label;
            if (directory == null) {
                results.put(key, new StorageVolumeInfo(label, -1L, -1L));
                continue;
            }
            try {
                StatFs storageStats = new StatFs(directory.getAbsolutePath());
                long total = storageStats.getTotalBytes();
                long available = storageStats.getAvailableBytes();
                if (total <= 0L || available < 0L || available > total) {
                    results.put(key, new StorageVolumeInfo(label, -1L, -1L));
                    continue;
                }
                results.put(key, new StorageVolumeInfo(label, total, available));
            } catch (RuntimeException ignored) {
                results.put(key, new StorageVolumeInfo(label, -1L, -1L));
            }
        }
        return new ArrayList<>(results.values());
    }

    private void updateAdditionalStorageVolumes(List<StorageVolumeInfo> volumes) {
        if (volumes == null) {
            storageVolumes.setText(R.string.device_monitor_unavailable);
            return;
        }
        if (volumes.isEmpty()) {
            storageVolumes.setText(R.string.device_monitor_storage_no_additional_volumes);
            return;
        }
        StringBuilder value = new StringBuilder();
        for (StorageVolumeInfo volume : volumes) {
            if (value.length() > 0) value.append('\n');
            if (volume.totalBytes <= 0L || volume.availableBytes < 0L
                    || volume.availableBytes > volume.totalBytes) {
                value.append(getString(R.string.device_monitor_storage_volume_unavailable,
                        volume.label));
                continue;
            }
            long used = Math.max(0L, volume.totalBytes - volume.availableBytes);
            value.append(getString(R.string.device_monitor_storage_volume_value,
                    volume.label,
                    formatStorageBytes(used),
                    formatStorageBytes(volume.availableBytes),
                    formatStorageBytes(volume.totalBytes)));
        }
        storageVolumes.setText(value.toString());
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
        updateAdditionalStorageVolumes(info.additionalVolumes);
    }

    private void setStorageValue(TextView view, long bytes) {
        view.setText(bytes >= 0L ? formatStorageBytes(bytes)
                : getString(R.string.device_monitor_unavailable));
    }

    private StorageInfo readStorageInfo() {
        try {
            StorageStatsManager stats = (StorageStatsManager) getSystemService(STORAGE_STATS_SERVICE);
            if (stats != null) {
                long total = stats.getTotalBytes(StorageManager.UUID_DEFAULT);
                long free = stats.getFreeBytes(StorageManager.UUID_DEFAULT);
                if (total > 0L && free >= 0L && free <= total) {
                    return new StorageInfo(total, free, total - free);
                }
            }
        } catch (IOException | RuntimeException ignored) {
        }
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
        float[][] batteryCurrentValues = new float[1][count];
        float[][] batteryVoltageValues = new float[1][count];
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
            batteryCurrentValues[0][i] = sample.batteryCurrentMilliamps;
            batteryVoltageValues[0][i] = sample.batteryVoltageMillivolts;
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
        batteryCurrentChart.setChartData(
                getString(R.string.device_monitor_battery_current_chart_title),
                new String[]{getString(R.string.device_monitor_battery_current_chart_series)},
                batteryCurrentValues, getString(R.string.device_monitor_current_unit),
                times, firstTime, now);
        batteryVoltageChart.setChartData(
                getString(R.string.device_monitor_battery_voltage_chart_title),
                new String[]{getString(R.string.device_monitor_battery_voltage_chart_series)},
                batteryVoltageValues, getString(R.string.device_monitor_voltage_unit),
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
        cpuUsageReader.reset();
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
        handler.removeCallbacks(uptimeTicker);
        activityResumed = true;
        handler.post(sampler);
        handler.post(uptimeTicker);
        if (systemSensorsExpanded) startSensorMonitoring();
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        stopSensorMonitoring();
        handler.removeCallbacks(sampler);
        handler.removeCallbacks(uptimeTicker);
        resetCpuBaselines();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        activityDestroyed = true;
        handler.removeCallbacks(sampler);
        handler.removeCallbacks(uptimeTicker);
        stopSensorMonitoring();
        appStorageExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }

    private static final class BatteryInfo {
        int level = -1;
        int temperatureTenthsC = -1;
        int voltageMv = -1;
        int currentMicroamps = Integer.MIN_VALUE;
        int averageCurrentMicroamps = Integer.MIN_VALUE;
        long chargeCounterMicroampHours = -1L;
        long fullChargeCapacityMicroampHours = -1L;
        long designCapacityMicroampHours = -1L;
        long cycleCount = -1L;
        long maxChargingCurrentMicroamps = -1L;
        long maxChargingVoltageMicrovolts = -1L;
        long estimatedTimeMillis = -1L;
        boolean estimatedTimeToFull;
        float powerWatts = Float.NaN;
        String statusLabel = "";
        String healthLabel = "";
        String technologyLabel = "";
    }

    private static final class BatteryPowerSupplyInfo {
        final long chargeCounterMicroampHours;
        final long currentNowMicroamps;
        final long averageCurrentMicroamps;
        final long fullChargeCapacityMicroampHours;
        final long designCapacityMicroampHours;
        final long cycleCount;

        BatteryPowerSupplyInfo() {
            this(-1L, -1L, -1L, -1L, -1L, -1L);
        }

        BatteryPowerSupplyInfo(long chargeCounterMicroampHours,
                               long currentNowMicroamps,
                               long averageCurrentMicroamps,
                               long fullChargeCapacityMicroampHours,
                               long designCapacityMicroampHours,
                               long cycleCount) {
            this.chargeCounterMicroampHours = chargeCounterMicroampHours;
            this.currentNowMicroamps = currentNowMicroamps;
            this.averageCurrentMicroamps = averageCurrentMicroamps;
            this.fullChargeCapacityMicroampHours = fullChargeCapacityMicroampHours;
            this.designCapacityMicroampHours = designCapacityMicroampHours;
            this.cycleCount = cycleCount;
        }
    }

    private static final class CpuFrequencyInfo {
        final long currentKiloHertz;
        final long minimumKiloHertz;
        final long maximumKiloHertz;

        CpuFrequencyInfo(long currentKiloHertz, long minimumKiloHertz, long maximumKiloHertz) {
            this.currentKiloHertz = currentKiloHertz;
            this.minimumKiloHertz = minimumKiloHertz;
            this.maximumKiloHertz = maximumKiloHertz;
        }
    }

    private static final class StorageInfo {
        final long totalBytes;
        final long availableBytes;
        final long usedBytes;

        StorageInfo() {
            this(-1L, -1L, -1L);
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
        final List<StorageVolumeInfo> additionalVolumes;

        AppStorageInfo() {
            this(-1L, -1L, -1L, -1L, -1L, null);
        }

        AppStorageInfo(long dataBytes, long cacheBytes, long apkBytes,
                       long externalBytes, long totalBytes, List<StorageVolumeInfo> additionalVolumes) {
            this.dataBytes = dataBytes;
            this.cacheBytes = cacheBytes;
            this.apkBytes = apkBytes;
            this.externalBytes = externalBytes;
            this.totalBytes = totalBytes;
            this.additionalVolumes = additionalVolumes;
        }
    }

    private static final class StorageVolumeInfo {
        final String label;
        final long totalBytes;
        final long availableBytes;

        StorageVolumeInfo(String label, long totalBytes, long availableBytes) {
            this.label = label;
            this.totalBytes = totalBytes;
            this.availableBytes = availableBytes;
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
        final float batteryCurrentMilliamps;
        final float batteryVoltageMillivolts;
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
               float batteryPercent, float batteryTemperatureC,
               float batteryCurrentMilliamps, float batteryVoltageMillivolts,
               float brightnessPercent,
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
            this.batteryCurrentMilliamps = batteryCurrentMilliamps;
            this.batteryVoltageMillivolts = batteryVoltageMillivolts;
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
