package wallet.tools;

import android.content.Context;
import android.util.AttributeSet;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Currency;
import java.util.List;
import java.util.Locale;

import wallet.main.R;
import wallet.ui.chart.ChartData;
import wallet.ui.chart.ChartFormatter;
import wallet.ui.chart.ChartSeries;
import wallet.ui.chart.ChartView;

/** Expense-chart data adapter. All chart drawing is provided by the shared ChartRenderer. */
public final class ExpenseAnalyticsChartView extends ChartView {
    public static final int MODE_DAILY = 1;
    public static final int MODE_MONTHLY = 2;
    public static final int MODE_CUMULATIVE = 3;
    public static final int MODE_CATEGORY = 4;

    public ExpenseAnalyticsChartView(Context context) {
        super(context);
    }

    public ExpenseAnalyticsChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ExpenseAnalyticsChartView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setChartData(int chartMode, List<String> xLabels,
                             List<BigDecimal> firstSeries, List<BigDecimal> secondSeries,
                             List<String> segmentLabels, String firstLabel, String secondLabel,
                             String center, String code, Locale activeLocale) {
        String[] labels = xLabels == null ? new String[0] : xLabels.toArray(new String[0]);
        String[] segments = segmentLabels == null ? new String[0]
                : segmentLabels.toArray(new String[0]);
        ChartData.Type type;
        if (chartMode == MODE_CATEGORY) type = ChartData.Type.DONUT;
        else if (chartMode == MODE_MONTHLY) type = ChartData.Type.GROUPED_BAR;
        else type = ChartData.Type.LINE;

        ChartData.Builder builder = ChartData.builder(type)
                .labels(chartMode == MODE_CATEGORY ? segments : labels)
                .centerLabel(center)
                .formatter(new ExpenseFormatter(code, activeLocale))
                .emptyMessage(getResources().getString(R.string.chart_no_sample));
        if (firstSeries != null) {
            builder.addSeries(new ChartSeries(chartMode == MODE_CATEGORY ? "" : firstLabel,
                    toDoubleArray(firstSeries)));
        }
        if (secondSeries != null && chartMode != MODE_CATEGORY) {
            builder.addSeries(new ChartSeries(secondLabel, toDoubleArray(secondSeries)));
        }
        super.setChartData(builder.build());
    }

    private static double[] toDoubleArray(List<BigDecimal> source) {
        double[] values = new double[source == null ? 0 : source.size()];
        for (int index = 0; index < values.length; index++) {
            BigDecimal value = source.get(index);
            values[index] = value == null ? Double.NaN : value.doubleValue();
        }
        return values;
    }

    private static final class ExpenseFormatter extends ChartFormatter {
        private final String currencyCode;
        private final Locale locale;

        ExpenseFormatter(String currencyCode, Locale locale) {
            this.currencyCode = currencyCode == null ? "USD" : currencyCode;
            this.locale = locale == null ? Locale.getDefault() : locale;
        }

        @Override
        public String formatValue(Context context, double value) {
            try {
                NumberFormat format = NumberFormat.getCurrencyInstance(locale);
                Currency currency = Currency.getInstance(currencyCode);
                format.setCurrency(currency);
                int digits = Math.max(0, currency.getDefaultFractionDigits());
                format.setMinimumFractionDigits(digits);
                format.setMaximumFractionDigits(digits);
                return format.format(value);
            } catch (RuntimeException ignored) {
                return formatAxis(context, value) + " " + currencyCode;
            }
        }

        @Override
        public String formatAxis(Context context, double value) {
            double magnitude = Math.abs(value);
            double divisor = magnitude >= 1_000_000_000d ? 1_000_000_000d
                    : magnitude >= 1_000_000d ? 1_000_000d
                    : magnitude >= 10_000d ? 1_000d : 1d;
            String suffix = divisor == 1_000_000_000d
                    ? context.getString(R.string.expense_chart_suffix_billion)
                    : divisor == 1_000_000d
                    ? context.getString(R.string.expense_chart_suffix_million)
                    : divisor == 1_000d
                    ? context.getString(R.string.expense_chart_suffix_thousand) : "";
            NumberFormat format = NumberFormat.getNumberInstance(locale);
            format.setMaximumFractionDigits(divisor == 1d ? 0 : 1);
            return format.format(value / divisor) + suffix;
        }
    }
}
