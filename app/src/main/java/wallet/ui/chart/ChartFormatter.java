package wallet.ui.chart;

import android.content.Context;

import java.text.NumberFormat;
import java.util.Locale;

/** Formatting hooks shared by every chart type. */
public abstract class ChartFormatter {
    public String formatValue(Context context, double value) {
        NumberFormat format = NumberFormat.getNumberInstance(Locale.getDefault());
        format.setMaximumFractionDigits(2);
        return format.format(value);
    }

    public String formatAxis(Context context, double value) {
        double absolute = Math.abs(value);
        double divisor = absolute >= 1_000_000_000d ? 1_000_000_000d
                : absolute >= 1_000_000d ? 1_000_000d
                : absolute >= 10_000d ? 1_000d : 1d;
        String suffix = divisor == 1_000_000_000d ? "B"
                : divisor == 1_000_000d ? "M" : divisor == 1_000d ? "k" : "";
        NumberFormat format = NumberFormat.getNumberInstance(Locale.getDefault());
        format.setMaximumFractionDigits(1);
        return format.format(value / divisor) + suffix;
    }

    public String formatX(Context context, ChartData data, int index, boolean tooltip) {
        if (data.hasTimestamps()) return formatTime(context, data, data.timestampAt(index), tooltip);
        String[] labels = data.getLabels();
        return index >= 0 && index < labels.length ? labels[index] : "";
    }

    public String formatTime(Context context, ChartData data, long timeMillis, boolean tooltip) {
        if (timeMillis <= 0L) return "";
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat(
                tooltip ? "yyyy-MM-dd HH:mm" : "MM/dd", Locale.getDefault());
        return format.format(new java.util.Date(timeMillis));
    }

    /** Axis-only time formatting hook for charts with limited horizontal space. */
    public String formatAxisTime(Context context, ChartData data, long timeMillis,
                                 boolean compact) {
        return formatTime(context, data, timeMillis, false);
    }

    public static ChartFormatter numbers() {
        return new ChartFormatter() { };
    }
}
