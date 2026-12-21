package wallet.device;

import android.app.ActivityManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.widget.Toolbar;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.text.NumberFormat;
import java.util.ArrayList;

import wallet.main.R;
import wallet.ui.chart.TimeSeriesChartView;
import wallet.ui.BaseActivity;

/** Displays device information that is available to an ordinary, non-rooted app. */
public final class DeviceMonitorActivity extends BaseActivity {

    private static final long SAMPLE_INTERVAL_MILLIS = 1_000L;
    private static final int MAX_SAMPLES = 900;
    private static final int[] RANGE_MINUTES = {1, 5, 15};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayList<Sample> samples = new ArrayList<>();

    private TextView cpuUsage;
    private TextView appCpuUsage;
    private TextView cpuModel;
    private TextView cpuCores;
    private TextView memoryUsed;
    private TextView memoryAvailable;
    private TextView memoryTotal;
    private TextView appMemory;
    private TextView batteryLevel;
    private TextView batteryState;
    private TextView batteryTemperature;
    private TextView batteryVoltage;
    private TextView batteryCurrent;
    private TextView batteryHealth;
    private TextView screenResolution;
    private TextView screenRefreshRate;
    private TextView screenDensity;
    private TextView screenBrightness;
    private TextView screenOrientation;
    private TextView updatedAt;
    private Spinner chartTimeRange;
    private TimeSeriesChartView cpuChart;
    private TimeSeriesChartView memoryChart;
    private TimeSeriesChartView batteryChart;
    private TimeSeriesChartView screenChart;

    private long previousCpuTotal = -1L;
    private long previousCpuIdle = -1L;
    private long previousAppCpuTime = -1L;
    private long previousElapsedTime = -1L;
    private int chartRangeIndex = 1;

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
        batteryLevel = findViewById(R.id.deviceMonitorBatteryLevel);
        batteryState = findViewById(R.id.deviceMonitorBatteryState);
        batteryTemperature = findViewById(R.id.deviceMonitorBatteryTemperature);
        batteryVoltage = findViewById(R.id.deviceMonitorBatteryVoltage);
        batteryCurrent = findViewById(R.id.deviceMonitorBatteryCurrent);
        batteryHealth = findViewById(R.id.deviceMonitorBatteryHealth);
        screenResolution = findViewById(R.id.deviceMonitorScreenResolution);
        screenRefreshRate = findViewById(R.id.deviceMonitorScreenRefreshRate);
        screenDensity = findViewById(R.id.deviceMonitorScreenDensity);
        screenBrightness = findViewById(R.id.deviceMonitorScreenBrightness);
        screenOrientation = findViewById(R.id.deviceMonitorScreenOrientation);
        updatedAt = findViewById(R.id.deviceMonitorUpdatedAt);
        chartTimeRange = findViewById(R.id.deviceMonitorChartTimeRange);
        cpuChart = findViewById(R.id.deviceMonitorCpuChart);
        memoryChart = findViewById(R.id.deviceMonitorMemoryChart);
        batteryChart = findViewById(R.id.deviceMonitorBatteryChart);
        screenChart = findViewById(R.id.deviceMonitorScreenChart);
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
        if (activityManager != null) {
            activityManager.getMemoryInfo(memoryInfo);
            if (memoryInfo.totalMem > 0L) {
                memoryUsedPercent = clampPercent(100f * (memoryInfo.totalMem - memoryInfo.availMem)
                        / (float) memoryInfo.totalMem);
            }
            memoryUsed.setText(formatBytes(Math.max(0L, memoryInfo.totalMem - memoryInfo.availMem)));
            memoryAvailable.setText(formatBytes(memoryInfo.availMem));
            memoryTotal.setText(formatBytes(memoryInfo.totalMem));
            try {
                Debug.MemoryInfo[] processMemory = activityManager.getProcessMemoryInfo(
                        new int[]{Process.myPid()});
                if (processMemory != null && processMemory.length > 0) {
                    appMemory.setText(getString(R.string.device_monitor_memory_app_value,
                            formatMegabytes(processMemory[0].getTotalPss() / 1024f)));
                } else {
                    appMemory.setText(R.string.device_monitor_unavailable);
                }
            } catch (RuntimeException ignored) {
                appMemory.setText(R.string.device_monitor_unavailable);
            }
        } else {
            setUnavailable(memoryUsed, memoryAvailable, memoryTotal, appMemory);
        }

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
        samples.add(new Sample(now, systemCpuPercent, appCpuPercent, memoryUsedPercent,
                batteryPercent, brightnessPercent));
        while (samples.size() > MAX_SAMPLES) samples.remove(0);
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
        }
        return result;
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
        int count = visible.size();
        long[] times = new long[count];
        float[][] cpuValues = new float[2][count];
        float[][] memoryValues = new float[1][count];
        float[][] batteryValues = new float[1][count];
        float[][] screenValues = new float[1][count];
        for (int i = 0; i < count; i++) {
            Sample sample = visible.get(i);
            times[i] = sample.time;
            cpuValues[0][i] = sample.cpuPercent;
            cpuValues[1][i] = sample.appCpuPercent;
            memoryValues[0][i] = sample.memoryPercent;
            batteryValues[0][i] = sample.batteryPercent;
            screenValues[0][i] = sample.brightnessPercent;
        }
        long firstTime = count > 0 ? times[0] : rangeStart;
        cpuChart.setChartData(getString(R.string.device_monitor_cpu_chart_title),
                new String[]{getString(R.string.device_monitor_cpu_chart_series),
                        getString(R.string.device_monitor_cpu_chart_app_series)},
                cpuValues, getString(R.string.device_monitor_percent_unit), times, firstTime, now);
        memoryChart.setChartData(getString(R.string.device_monitor_memory_chart_title),
                new String[]{getString(R.string.device_monitor_memory_chart_series)},
                memoryValues, getString(R.string.device_monitor_percent_unit), times, firstTime, now);
        batteryChart.setChartData(getString(R.string.device_monitor_battery_chart_title),
                new String[]{getString(R.string.device_monitor_battery_chart_series)},
                batteryValues, getString(R.string.device_monitor_percent_unit), times, firstTime, now);
        screenChart.setChartData(getString(R.string.device_monitor_screen_chart_title),
                new String[]{getString(R.string.device_monitor_screen_chart_series)},
                screenValues, getString(R.string.device_monitor_percent_unit), times, firstTime, now);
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
        handler.removeCallbacks(sampler);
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
        String statusLabel = "";
        String healthLabel = "";
    }

    private static final class Sample {
        final long time;
        final float cpuPercent;
        final float appCpuPercent;
        final float memoryPercent;
        final float batteryPercent;
        final float brightnessPercent;

        Sample(long time, float cpuPercent, float appCpuPercent, float memoryPercent,
               float batteryPercent, float brightnessPercent) {
            this.time = time;
            this.cpuPercent = cpuPercent;
            this.appCpuPercent = appCpuPercent;
            this.memoryPercent = memoryPercent;
            this.batteryPercent = batteryPercent;
            this.brightnessPercent = brightnessPercent;
        }
    }
}
