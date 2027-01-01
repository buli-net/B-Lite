package wallet.ui.chart;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import wallet.main.R;

/**
 * Generic chart widget. New screens should use this view and provide ChartData.
 * Do not create screen-specific Canvas views; add data/configuration through ChartData instead.
 */
public class ChartView extends View {
    private static final long SELECTION_DISPLAY_DURATION_MS = 3_000L;

    private final ChartRenderer renderer = new ChartRenderer();
    private final Runnable hideSelectionRunnable = new Runnable() {
        @Override public void run() {
            selectedIndex = -1;
            selectedTimeMillis = -1L;
            invalidate();
        }
    };

    private ChartStyle style;
    private ChartData data;
    private int selectedIndex = -1;
    private long selectedTimeMillis = -1L;
    private float downX;
    private float downY;
    private boolean movedHorizontally;

    public ChartView(Context context) {
        super(context);
        initialize();
    }

    public ChartView(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public ChartView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    private void initialize() {
        style = ChartStyle.from(getContext());
        data = ChartData.builder(ChartData.Type.LINE)
                .emptyMessage(getContext().getString(R.string.chart_no_sample)).build();
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        setFocusable(true);
        setClickable(true);
    }

    public void setChartData(ChartData chartData) {
        long previousSelectedTime = selectedTimeMillis;
        boolean preserveSelection = selectedIndex >= 0 && previousSelectedTime > 0L;
        data = chartData == null
                ? ChartData.builder(ChartData.Type.LINE)
                .emptyMessage(getContext().getString(R.string.chart_no_sample)).build()
                : chartData;
        if (preserveSelection && data.hasTimestamps()) {
            selectedIndex = renderer.nearestIndexForTime(previousSelectedTime, data);
            if (selectedIndex >= 0) {
                selectedTimeMillis = data.getTimeSelectionPolicy()
                        == ChartData.TimeSelectionPolicy.PREVIOUS_OR_EQUAL
                        ? previousSelectedTime
                        : renderer.selectedTimeAt(selectedIndex, data);
            } else {
                selectedTimeMillis = -1L;
                removeCallbacks(hideSelectionRunnable);
            }
        } else {
            selectedIndex = -1;
            selectedTimeMillis = -1L;
            removeCallbacks(hideSelectionRunnable);
        }
        setContentDescription(buildAccessibilityDescription());
        invalidate();
    }

    public ChartData getChartData() {
        return data;
    }

    public void refreshChartStyle() {
        style = ChartStyle.from(getContext());
        invalidate();
    }

    private String buildAccessibilityDescription() {
        StringBuilder result = new StringBuilder(data.getTitle());
        for (ChartSeries series : data.getSeries()) {
            double[] values = series.getValues();
            double latest = Double.NaN;
            for (int i = values.length - 1; i >= 0; i--) {
                if (Double.isFinite(values[i])) { latest = values[i]; break; }
            }
            result.append(". ").append(series.getLabel()).append(": ");
            if (Double.isFinite(latest)) {
                result.append(data.getFormatter().formatValue(getContext(), latest));
            } else {
                result.append(data.getEmptyMessage());
            }
        }
        return result.toString();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (style == null) style = ChartStyle.from(getContext());
        renderer.draw(canvas, this, data, style, selectedIndex, selectedTimeMillis);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (data == null || !data.hasFiniteValues() || data.getType() == ChartData.Type.DONUT) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                movedHorizontally = false;
                removeCallbacks(hideSelectionRunnable);
                return true;
            case MotionEvent.ACTION_MOVE:
                float deltaX = Math.abs(event.getX() - downX);
                float deltaY = Math.abs(event.getY() - downY);
                if (deltaX > deltaY) {
                    movedHorizontally = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    selectAt(event.getX());
                    return true;
                }
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return false;
            case MotionEvent.ACTION_UP:
                if (!movedHorizontally) selectAt(event.getX());
                performClick();
                scheduleSelectionDismissal();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            case MotionEvent.ACTION_CANCEL:
                scheduleSelectionDismissal();
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return true;
        }
    }

    private void selectAt(float x) {
        selectedIndex = renderer.indexAt(x, data);
        if (selectedIndex < 0) {
            selectedTimeMillis = -1L;
        } else if (data.hasTimestamps()
                && data.getTimeSelectionPolicy() == ChartData.TimeSelectionPolicy.PREVIOUS_OR_EQUAL) {
            // Step-series values come from the previous sample, while the cursor follows touch time.
            selectedTimeMillis = renderer.timeAt(x, data);
        } else {
            selectedTimeMillis = renderer.selectedTimeAt(selectedIndex, data);
        }
        invalidate();
    }

    private void scheduleSelectionDismissal() {
        removeCallbacks(hideSelectionRunnable);
        postDelayed(hideSelectionRunnable, SELECTION_DISPLAY_DURATION_MS);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(hideSelectionRunnable);
        selectedIndex = -1;
        selectedTimeMillis = -1L;
        super.onDetachedFromWindow();
    }
}
