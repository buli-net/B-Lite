package wallet.ui.chart;

/** Immutable values and label for one series in a shared chart. */
public final class ChartSeries {
    private final String label;
    private final double[] values;

    public ChartSeries(String label, double[] values) {
        this.label = label == null ? "" : label;
        this.values = values == null ? new double[0] : values.clone();
    }

    public String getLabel() {
        return label;
    }

    public double[] getValues() {
        return values.clone();
    }

    double valueAt(int index) {
        return index >= 0 && index < values.length ? values[index] : Double.NaN;
    }

    int size() {
        return values.length;
    }
}
