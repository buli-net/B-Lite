package wallet.main;

import android.content.Context;
import android.util.AttributeSet;

import org.bitcoinj.base.Coin;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import wallet.model.BalanceHistoryPoint;
import wallet.ui.chart.ChartData;
import wallet.ui.chart.ChartFormatter;
import wallet.ui.chart.ChartSeries;
import wallet.ui.chart.ChartView;
import wallet.util.MoneyFormatter;

/** Balance-history data adapter. The shared ChartView/ChartRenderer owns all drawing. */
public final class BalanceHistoryChartView extends ChartView {
    public static final int RANGE_1_DAY = 0;
    public static final int RANGE_7_DAYS = 1;
    public static final int RANGE_1_MONTH = 2;
    public static final int RANGE_3_MONTHS = 3;
    public static final int RANGE_6_MONTHS = 4;
    public static final int RANGE_1_YEAR = 5;
    public static final int RANGE_ALL = 6;

    private static final long DAY_MS = 24L * 60L * 60L * 1000L;

    private List<BalanceHistoryPoint> history = new ArrayList<>();
    private List<BalanceHistoryPoint> visiblePoints = new ArrayList<>();
    private boolean historyAvailable;
    private long historyStartTimeMillis;
    private long visibleStartMillis;
    private long visibleEndMillis;
    private int range = RANGE_1_YEAR;

    public BalanceHistoryChartView(Context context) {
        super(context);
    }

    public BalanceHistoryChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public BalanceHistoryChartView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setHistory(List<BalanceHistoryPoint> points,
                           long historyStartTimeMillis,
                           boolean available) {
        history = points == null ? new ArrayList<>() : new ArrayList<>(points);
        this.historyStartTimeMillis = historyStartTimeMillis;
        historyAvailable = available;
        rebuildVisiblePoints();
        updateChartData();
    }

    public void setRange(int selectedRange) {
        if (selectedRange < RANGE_1_DAY || selectedRange > RANGE_ALL) {
            selectedRange = RANGE_1_YEAR;
        }
        if (range == selectedRange) return;
        range = selectedRange;
        rebuildVisiblePoints();
        updateChartData();
    }

    public void refreshDisplayUnit() {
        updateChartData();
    }

    private void rebuildVisiblePoints() {
        visiblePoints.clear();
        if (!historyAvailable || history.isEmpty()) return;

        long now = System.currentTimeMillis();
        Calendar rangeCalendar = Calendar.getInstance();
        rangeCalendar.setTimeInMillis(now);
        switch (range) {
            case RANGE_1_DAY:
                rangeCalendar.add(Calendar.DAY_OF_YEAR, -1);
                break;
            case RANGE_7_DAYS:
                rangeCalendar.add(Calendar.DAY_OF_YEAR, -7);
                break;
            case RANGE_1_MONTH:
                rangeCalendar.add(Calendar.MONTH, -1);
                break;
            case RANGE_3_MONTHS:
                rangeCalendar.add(Calendar.MONTH, -3);
                break;
            case RANGE_6_MONTHS:
                rangeCalendar.add(Calendar.MONTH, -6);
                break;
            case RANGE_ALL:
                rangeCalendar.setTimeInMillis(historyStartTimeMillis);
                break;
            case RANGE_1_YEAR:
            default:
                rangeCalendar.add(Calendar.YEAR, -1);
                break;
        }
        long rangeStart = rangeCalendar.getTimeInMillis();
        visibleStartMillis = range == RANGE_ALL ? historyStartTimeMillis : rangeStart;
        visibleEndMillis = Math.max(now, visibleStartMillis + 1L);

        BalanceHistoryPoint startingPoint = history.get(0);
        for (BalanceHistoryPoint point : history) {
            if (point.timestampMillis > visibleStartMillis) break;
            startingPoint = point;
        }
        visiblePoints.add(new BalanceHistoryPoint(visibleStartMillis,
                startingPoint.balanceSatoshis));
        for (BalanceHistoryPoint point : history) {
            if (point.timestampMillis > visibleStartMillis
                    && point.timestampMillis <= visibleEndMillis) {
                visiblePoints.add(point);
            }
        }
        BalanceHistoryPoint last = visiblePoints.get(visiblePoints.size() - 1);
        if (last.timestampMillis < visibleEndMillis) {
            visiblePoints.add(new BalanceHistoryPoint(visibleEndMillis,
                    last.balanceSatoshis));
        }
    }

    private void updateChartData() {
        ChartData.Builder builder = ChartData.builder(ChartData.Type.STEP_LINE)
                .timeSelectionPolicy(ChartData.TimeSelectionPolicy.PREVIOUS_OR_EQUAL)
                .emptyMessage(getContext().getString(R.string.balance_history_unavailable))
                .formatter(new BalanceFormatter())
                .timeRange(visibleStartMillis, visibleEndMillis);
        if (!historyAvailable || visiblePoints.isEmpty()) {
            super.setChartData(builder.build());
            return;
        }

        long maximumBalance = 0L;
        double[] values = new double[visiblePoints.size()];
        long[] timestamps = new long[visiblePoints.size()];
        for (int index = 0; index < visiblePoints.size(); index++) {
            BalanceHistoryPoint point = visiblePoints.get(index);
            maximumBalance = Math.max(maximumBalance, point.balanceSatoshis);
            values[index] = point.balanceSatoshis;
            timestamps[index] = point.timestampMillis;
        }
        long margin = maximumBalance / 10L;
        if (maximumBalance % 10L != 0L) margin++;
        margin = Math.max(1L, margin);
        long maximum = maximumBalance > Long.MAX_VALUE - margin
                ? Long.MAX_VALUE : maximumBalance + margin;
        builder.timestamps(timestamps)
                .timeRange(visibleStartMillis, visibleEndMillis)
                .axisRange(0d, Math.max(1d, (double) maximum))
                .addSeries(new ChartSeries("", values));
        super.setChartData(builder.build());
    }

    private final class BalanceFormatter extends ChartFormatter {
        @Override
        public String formatValue(Context context, double value) {
            return MoneyFormatter.format(context, Coin.valueOf(Math.max(0L, Math.round(value))));
        }

        @Override
        public String formatAxis(Context context, double value) {
            return formatValue(context, value);
        }

        @Override
        public String formatX(Context context, ChartData data, int index, boolean tooltip) {
            return formatTime(context, data, data.timestampAt(index), tooltip);
        }

        @Override
        public String formatTime(Context context, ChartData data, long time, boolean tooltip) {
            String pattern;
            if (tooltip) {
                pattern = "yyyy-MM-dd HH:mm";
            } else if (range == RANGE_1_DAY) {
                pattern = "HH:mm";
            } else if (range == RANGE_1_YEAR
                    || (range == RANGE_ALL && visibleEndMillis - visibleStartMillis > 180L * DAY_MS)) {
                pattern = "MM/yy";
            } else {
                pattern = "dd/MM";
            }
            return new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date(time));
        }
    }
}
