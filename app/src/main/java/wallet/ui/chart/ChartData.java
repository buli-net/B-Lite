package wallet.ui.chart;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Immutable chart input. Screens provide data and a type; the shared engine owns rendering. */
public final class ChartData {
    public enum Type {
        LINE,
        TIME_SERIES,
        AREA,
        STEP_LINE,
        SCATTER,
        GROUPED_BAR,
        STACKED_BAR,
        DONUT
    }

    public enum TimeSelectionPolicy {
        NEAREST_SAMPLE,
        PREVIOUS_OR_EQUAL
    }

    private final Type type;
    private final String title;
    private final String unit;
    private final String centerLabel;
    private final String emptyMessage;
    private final List<ChartSeries> series;
    private final String[] labels;
    private final long[] timestamps;
    private final long rangeStartMillis;
    private final long rangeEndMillis;
    private final double axisMin;
    private final double axisMax;
    private final boolean hasAxisBounds;
    private final boolean showLatestValues;
    private final TimeSelectionPolicy timeSelectionPolicy;
    private final ChartFormatter formatter;

    private ChartData(Builder builder) {
        type = builder.type;
        title = builder.title;
        unit = builder.unit;
        centerLabel = builder.centerLabel;
        emptyMessage = builder.emptyMessage;
        series = Collections.unmodifiableList(new ArrayList<>(builder.series));
        labels = builder.labels == null ? new String[0] : builder.labels.clone();
        timestamps = builder.timestamps == null ? new long[0] : builder.timestamps.clone();
        rangeStartMillis = builder.rangeStartMillis;
        rangeEndMillis = builder.rangeEndMillis;
        axisMin = builder.axisMin;
        axisMax = builder.axisMax;
        hasAxisBounds = builder.hasAxisBounds;
        showLatestValues = builder.showLatestValues;
        timeSelectionPolicy = builder.timeSelectionPolicy;
        formatter = builder.formatter == null ? ChartFormatter.numbers() : builder.formatter;
    }

    public static Builder builder(Type type) {
        return new Builder(type);
    }

    public Type getType() { return type; }
    public String getTitle() { return title; }
    public String getUnit() { return unit; }
    public String getCenterLabel() { return centerLabel; }
    public String getEmptyMessage() { return emptyMessage; }
    public List<ChartSeries> getSeries() { return series; }
    public String[] getLabels() { return labels.clone(); }
    public long[] getTimestamps() { return timestamps.clone(); }
    public boolean hasTimestamps() { return timestamps.length > 0; }
    public long timestampAt(int index) {
        return index >= 0 && index < timestamps.length ? timestamps[index] : 0L;
    }
    public long getRangeStartMillis() { return rangeStartMillis; }
    public long getRangeEndMillis() { return rangeEndMillis; }
    public double getAxisMin() { return axisMin; }
    public double getAxisMax() { return axisMax; }
    public boolean hasAxisBounds() { return hasAxisBounds; }
    public boolean shouldShowLatestValues() { return showLatestValues; }
    public TimeSelectionPolicy getTimeSelectionPolicy() { return timeSelectionPolicy; }
    public ChartFormatter getFormatter() { return formatter; }

    public int getPointCount() {
        int count = Math.max(labels.length, timestamps.length);
        for (ChartSeries item : series) count = Math.max(count, item.size());
        return count;
    }

    public boolean hasFiniteValues() {
        for (ChartSeries item : series) {
            for (double value : item.getValues()) {
                if (Double.isFinite(value)) return true;
            }
        }
        return false;
    }

    public static final class Builder {
        private final Type type;
        private String title = "";
        private String unit = "";
        private String centerLabel = "";
        private String emptyMessage = "";
        private final List<ChartSeries> series = new ArrayList<>();
        private String[] labels;
        private long[] timestamps;
        private long rangeStartMillis;
        private long rangeEndMillis;
        private double axisMin;
        private double axisMax;
        private boolean hasAxisBounds;
        private boolean showLatestValues;
        private TimeSelectionPolicy timeSelectionPolicy = TimeSelectionPolicy.NEAREST_SAMPLE;
        private ChartFormatter formatter;

        private Builder(Type type) {
            this.type = type == null ? Type.LINE : type;
        }

        public Builder title(String value) { title = value == null ? "" : value; return this; }
        public Builder unit(String value) { unit = value == null ? "" : value; return this; }
        public Builder centerLabel(String value) { centerLabel = value == null ? "" : value; return this; }
        public Builder emptyMessage(String value) { emptyMessage = value == null ? "" : value; return this; }
        public Builder addSeries(ChartSeries value) { if (value != null) series.add(value); return this; }
        public Builder labels(String[] value) { labels = value == null ? null : value.clone(); return this; }
        public Builder timestamps(long[] value) { timestamps = value == null ? null : value.clone(); return this; }
        public Builder timeRange(long start, long end) { rangeStartMillis = start; rangeEndMillis = end; return this; }
        public Builder axisRange(double minimum, double maximum) {
            axisMin = minimum; axisMax = maximum; hasAxisBounds = Double.isFinite(minimum)
                    && Double.isFinite(maximum) && maximum > minimum; return this;
        }
        public Builder formatter(ChartFormatter value) { formatter = value; return this; }
        public Builder showLatestValues(boolean value) { showLatestValues = value; return this; }
        public Builder timeSelectionPolicy(TimeSelectionPolicy value) {
            timeSelectionPolicy = value == null ? TimeSelectionPolicy.NEAREST_SAMPLE : value;
            return this;
        }
        public ChartData build() { return new ChartData(this); }
    }
}
