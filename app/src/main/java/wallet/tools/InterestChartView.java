package wallet.tools;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;

import wallet.main.R;
import wallet.ui.chart.ChartData;
import wallet.ui.chart.ChartFormatter;
import wallet.ui.chart.ChartSeries;
import wallet.ui.chart.ChartView;

/** Interest-projection data adapter. Rendering and touch inspection use the shared chart engine. */
public final class InterestChartView extends ChartView {
    private LocalDate startDate;
    private LocalDate maturityDate;
    private Locale displayLocale = Locale.getDefault();
    private String currencyCode = "USD";
    private List<Series> series = new ArrayList<>();

    public InterestChartView(Context context) {
        super(context);
        setContentDescription(context.getString(R.string.calculator_growth_chart));
    }

    public InterestChartView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        setContentDescription(context.getString(R.string.calculator_growth_chart));
    }

    public InterestChartView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setContentDescription(context.getString(R.string.calculator_growth_chart));
    }

    public void setProjectionPeriod(@Nullable LocalDate start,
                                    @Nullable LocalDate maturity,
                                    @Nullable Locale locale,
                                    @Nullable String selectedCurrencyCode) {
        startDate = start;
        maturityDate = maturity;
        if (locale != null) displayLocale = locale;
        if (selectedCurrencyCode != null && !selectedCurrencyCode.trim().isEmpty()) {
            currencyCode = selectedCurrencyCode;
        }
        updateSharedChart();
    }

    public void setSeries(@Nullable List<Series> newSeries) {
        series = newSeries == null ? new ArrayList<>() : new ArrayList<>(newSeries);
        updateSharedChart();
    }

    private void updateSharedChart() {
        int pointCount = 0;
        for (Series item : series) pointCount = Math.max(pointCount, item.values.size());
        ChartData.Builder builder = ChartData.builder(ChartData.Type.LINE)
                .formatter(new InterestFormatter())
                .emptyMessage(getContext().getString(R.string.chart_no_sample));
        if (pointCount <= 0) {
            super.setChartData(builder.build());
            return;
        }

        long[] times = new long[pointCount];
        long startMillis = 0L;
        long endMillis = 0L;
        if (startDate != null && maturityDate != null) {
            long durationDays = Math.max(0L, ChronoUnit.DAYS.between(startDate, maturityDate));
            startMillis = startDate.atStartOfDay(java.time.ZoneId.systemDefault())
                    .toInstant().toEpochMilli();
            endMillis = maturityDate.atStartOfDay(java.time.ZoneId.systemDefault())
                    .toInstant().toEpochMilli();
            for (int index = 0; index < pointCount; index++) {
                long dayOffset = Math.round(durationDays * index / (double) Math.max(1, pointCount - 1));
                times[index] = startDate.plusDays(dayOffset)
                        .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
            }
            builder.timestamps(times).timeRange(startMillis, Math.max(startMillis + 1L, endMillis));
        } else {
            String[] labels = new String[pointCount];
            for (int index = 0; index < pointCount; index++) {
                labels[index] = index == 0 ? getContext().getString(R.string.calculator_chart_start)
                        : index == pointCount - 1 ? getContext().getString(R.string.calculator_chart_end) : "";
            }
            builder.labels(labels);
        }

        for (Series item : series) {
            double[] values = new double[pointCount];
            for (int index = 0; index < pointCount; index++) {
                if (item.values.isEmpty()) {
                    values[index] = Double.NaN;
                } else {
                    int mapped = pointCount <= 1 || item.values.size() <= 1 ? 0
                            : Math.max(0, Math.min(item.values.size() - 1,
                            Math.round(index * (item.values.size() - 1f) / (pointCount - 1f))));
                    Double value = item.values.get(mapped);
                    values[index] = value == null || !Double.isFinite(value)
                            ? Double.NaN : Math.max(0d, value);
                }
            }
            builder.addSeries(new ChartSeries(item.name, values));
        }
        super.setChartData(builder.build());
    }

    private final class InterestFormatter extends ChartFormatter {
        @Override
        public String formatValue(Context context, double value) {
            return formatMoney(value, 4);
        }

        @Override
        public String formatAxis(Context context, double value) {
            return formatMoney(value, 2);
        }

        private String formatMoney(double value, int maximumDigits) {
            Currency currency = currencyForDisplay();
            NumberFormat formatter = NumberFormat.getCurrencyInstance(displayLocale);
            formatter.setCurrency(currency);
            int digits = currency.getDefaultFractionDigits();
            if (digits < 0) digits = 2;
            digits = Math.min(digits, maximumDigits);
            formatter.setMinimumFractionDigits(digits);
            formatter.setMaximumFractionDigits(digits);
            formatter.setRoundingMode(RoundingMode.HALF_UP);
            return formatter.format(BigDecimal.valueOf(value).setScale(digits, RoundingMode.HALF_UP));
        }

        @Override
        public String formatX(Context context, ChartData data, int index, boolean tooltip) {
            if (data.hasTimestamps()) return formatTime(context, data, data.timestampAt(index), tooltip);
            String[] labels = data.getLabels();
            if (index == 0) return context.getString(R.string.calculator_chart_start);
            if (index == data.getPointCount() - 1) return context.getString(R.string.calculator_chart_end);
            return index >= 0 && index < labels.length ? labels[index] : "";
        }

        @Override
        public String formatTime(Context context, ChartData data, long timeMillis, boolean tooltip) {
            if (startDate == null || maturityDate == null) return "";
            LocalDate date = java.time.Instant.ofEpochMilli(timeMillis)
                    .atZone(java.time.ZoneId.systemDefault()).toLocalDate();
            long durationDays = Math.max(0L, ChronoUnit.DAYS.between(startDate, maturityDate));
            if (tooltip) {
                return date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                        .withLocale(displayLocale));
            }
            String pattern = durationDays <= 45L ? "d/M"
                    : durationDays <= 400L ? "d/M/yy" : "MMM yy";
            return date.format(DateTimeFormatter.ofPattern(pattern, displayLocale));
        }
    }

    private Currency currencyForDisplay() {
        try {
            return Currency.getInstance(currencyCode);
        } catch (IllegalArgumentException ex) {
            return Currency.getInstance("USD");
        }
    }

    public static final class Series {
        public final String name;
        public final List<Double> values;
        public final boolean invested;

        public Series(String name, List<Double> values, boolean invested) {
            this.name = name == null ? "" : name;
            this.values = values == null ? new ArrayList<>() : new ArrayList<>(values);
            this.invested = invested;
        }
    }
}
