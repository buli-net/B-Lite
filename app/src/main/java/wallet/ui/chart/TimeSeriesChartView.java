package wallet.ui.chart;

import android.content.Context;
import android.util.AttributeSet;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import wallet.main.R;

/** Compatibility adapter for existing Sync and Device Monitor layouts. Rendering is shared by ChartView. */
public final class TimeSeriesChartView extends ChartView {
    public TimeSeriesChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public TimeSeriesChartView(Context context) {
        super(context);
    }

    public void setChartData(String chartTitle, String[] names, float[][] chartValues,
                             String valueUnit, long[] sampleTimes) {
        long start = sampleTimes != null && sampleTimes.length > 0 ? sampleTimes[0] : 0L;
        long end = sampleTimes != null && sampleTimes.length > 0
                ? sampleTimes[sampleTimes.length - 1] : 0L;
        setChartData(chartTitle, names, chartValues, valueUnit, sampleTimes, start, end);
    }

    public void setChartData(String chartTitle, String[] names, float[][] chartValues,
                             String valueUnit, long[] sampleTimes,
                             long rangeStartMillis, long rangeEndMillis) {
        setChartData(chartTitle, names, chartValues, valueUnit, sampleTimes,
                rangeStartMillis, rangeEndMillis, true);
    }

    public void setChartData(String chartTitle, String[] names, float[][] chartValues,
                             String valueUnit, long[] sampleTimes,
                             long rangeStartMillis, long rangeEndMillis,
                             boolean showLatestValues) {
        ChartData.Builder builder = ChartData.builder(ChartData.Type.TIME_SERIES)
                .title(chartTitle)
                .unit(valueUnit)
                .timestamps(sampleTimes)
                .timeRange(rangeStartMillis, rangeEndMillis)
                .emptyMessage(getResources().getString(R.string.chart_no_sample))
                .showLatestValues(showLatestValues)
                .formatter(new TimeSeriesFormatter());
        if (chartValues != null) {
            for (int seriesIndex = 0; seriesIndex < chartValues.length; seriesIndex++) {
                float[] source = chartValues[seriesIndex];
                double[] converted = new double[source == null ? 0 : source.length];
                for (int index = 0; index < converted.length; index++) {
                    converted[index] = source[index];
                }
                String label = names != null && seriesIndex < names.length
                        ? names[seriesIndex] : "";
                builder.addSeries(new ChartSeries(label, converted));
            }
        }
        super.setChartData(builder.build());
    }
    private final class TimeSeriesFormatter extends ChartFormatter {
        @Override
        public String formatX(Context context, ChartData data, int index, boolean tooltip) {
            if (data.hasTimestamps()) return formatTime(context, data, data.timestampAt(index), tooltip);
            if (tooltip || index >= data.getPointCount() - 1) {
                return context.getString(R.string.chart_now);
            }
            int secondsAgo = Math.max(0, (4 - index) * 15);
            return context.getString(R.string.chart_seconds_ago, secondsAgo);
        }

        @Override
        public String formatTime(Context context, ChartData data, long timeMillis, boolean tooltip) {
            long start = data.getRangeStartMillis();
            long end = data.getRangeEndMillis();
            if (timeMillis <= 0L || end <= start) return context.getString(R.string.chart_now);
            long span = end - start;
            String pattern = tooltip ? "yyyy-MM-dd HH:mm:ss"
                    : span > 6L * 60L * 60L * 1000L ? "MM/dd HH:mm"
                    : span > 15L * 60L * 1000L ? "HH:mm" : "HH:mm:ss";
            return new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date(timeMillis));
        }

        @Override
        public String formatAxisTime(Context context, ChartData data, long timeMillis,
                                     boolean compact) {
            if (!compact) return formatTime(context, data, timeMillis, false);
            long start = data.getRangeStartMillis();
            long end = data.getRangeEndMillis();
            if (timeMillis <= 0L || end <= start) return context.getString(R.string.chart_now);
            long span = end - start;
            String pattern = span >= 12L * 60L * 60L * 1000L ? "MM/dd" : "HH:mm";
            return new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date(timeMillis));
        }
    }

}
