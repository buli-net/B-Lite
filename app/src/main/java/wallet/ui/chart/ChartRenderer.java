package wallet.ui.chart;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Rendering engine shared by every chart in the application. */
public final class ChartRenderer {
    private static final int AXIS_INTERVALS = 4;
    private static final int MAX_TOOLTIP_SERIES = 5;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float graphLeft;
    private float graphRight;
    private float graphTop;
    private float graphBottom;
    private double axisMin;
    private double axisMax;
    private float axisLabelWidth;
    private int legendRows;

    public void draw(Canvas canvas, View view, ChartData data, ChartStyle style,
                     int selectedIndex, long selectedTimeMillis) {
        if (data == null || !data.hasFiniteValues()) {
            drawEmpty(canvas, view, data, style);
            return;
        }
        if (data.getType() == ChartData.Type.DONUT) {
            drawDonut(canvas, view, data, style);
            return;
        }

        float width = view.getWidth();
        float height = view.getHeight();
        if (width <= style.dp(100) || height <= style.dp(80)) return;

        float headerBottom = style.dp(8);
        if (!data.getTitle().isEmpty()) {
            configureText(style, 13, style.getPrimaryText(), Paint.Align.LEFT, Paint.Style.FILL);
            paint.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT,
                    android.graphics.Typeface.BOLD));
            canvas.drawText(data.getTitle(), style.dp(2), style.dp(15), paint);
            configureText(style, 10, style.getSecondaryText(), Paint.Align.RIGHT, Paint.Style.FILL);
            canvas.drawText(data.getUnit(), width - style.dp(2), style.dp(15), paint);
            headerBottom = style.dp(23);
        }

        legendRows = drawLegend(canvas, data, style, headerBottom + style.dp(10));
        calculateAxisRange(data);
        paint.setTypeface(android.graphics.Typeface.DEFAULT);
        paint.setTextSize(style.sp(9));
        float widestLabel = 0f;
        for (int tick = 0; tick <= AXIS_INTERVALS; tick++) {
            widestLabel = Math.max(widestLabel, paint.measureText(formatAxis(data, view.getContext(), axisValue(tick))));
        }
        float maximumAxisWidth = Math.max(style.dp(24),
                Math.min(width * 0.38f, width - style.dp(100)));
        axisLabelWidth = Math.min(widestLabel, maximumAxisWidth);
        graphLeft = style.dp(7) + axisLabelWidth + style.dp(8);
        float endpointArea = calculateLatestValueArea(view, data, style);
        graphRight = width - style.dp(7) - endpointArea;
        graphTop = headerBottom + style.dp(legendRows > 0
                ? 24 + 14 * (legendRows - 1) : 4);
        graphBottom = height - style.dp(26);
        if (graphRight <= graphLeft + style.dp(12) || graphBottom <= graphTop + style.dp(8)) return;

        drawGrid(canvas, style);
        drawVerticalAxisLabels(canvas, view, data, style);
        drawSeries(canvas, data, style);
        drawLatestValueLabels(canvas, view, data, style);
        drawXAxisLabels(canvas, view, data, style);
        if (selectedIndex >= 0 && selectedIndex < data.getPointCount()) {
            drawSelection(canvas, view, data, style, selectedIndex, selectedTimeMillis);
        }
    }

    public int indexAt(float touchX, ChartData data) {
        int count = data == null ? 0 : data.getPointCount();
        if (count <= 0 || graphRight <= graphLeft) return -1;
        if (data.hasTimestamps() && data.getRangeEndMillis() > data.getRangeStartMillis()) {
            return selectTimeIndex(timeAt(touchX, data), data.getTimestamps(), data);
        }
        float clamped = clamp(touchX, graphLeft, graphRight);
        double fraction = (clamped - graphLeft) / Math.max(1f, graphRight - graphLeft);
        return Math.round((float) fraction * Math.max(0, count - 1));
    }

    /** Returns the exact time represented by a horizontal touch position on the plot. */
    public long timeAt(float touchX, ChartData data) {
        if (data == null || !data.hasTimestamps()) return -1L;
        long start = data.getRangeStartMillis();
        long end = data.getRangeEndMillis();
        if (end <= start || graphRight <= graphLeft) return -1L;
        float clamped = clamp(touchX, graphLeft, graphRight);
        double fraction = (clamped - graphLeft) / Math.max(1f, graphRight - graphLeft);
        return start + Math.round(fraction * (end - start));
    }

    public int nearestIndexForTime(long time, ChartData data) {
        if (data == null || !data.hasTimestamps()) return -1;
        long[] timestamps = data.getTimestamps();
        return selectTimeIndex(time, timestamps, data);
    }

    private int selectTimeIndex(long requestedTime, long[] timestamps, ChartData data) {
        int nearest = -1;
        long nearestDistance = Long.MAX_VALUE;
        int previous = -1;
        for (int index = 0; index < timestamps.length; index++) {
            if (!hasValueAt(data, index)) continue;
            if (timestamps[index] <= requestedTime) previous = index;
            long distance = timestamps[index] >= requestedTime
                    ? timestamps[index] - requestedTime : requestedTime - timestamps[index];
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = index;
            }
        }
        return data.getTimeSelectionPolicy() == ChartData.TimeSelectionPolicy.PREVIOUS_OR_EQUAL
                ? previous >= 0 ? previous : nearest : nearest;
    }

    public long selectedTimeAt(int index, ChartData data) {
        return data == null ? 0L : data.timestampAt(index);
    }

    private void drawEmpty(Canvas canvas, View view, ChartData data, ChartStyle style) {
        String message = data == null || data.getEmptyMessage().isEmpty()
                ? "" : data.getEmptyMessage();
        if (message.isEmpty()) return;
        configureText(style, 10, style.getSecondaryText(), Paint.Align.CENTER, Paint.Style.FILL);
        canvas.drawText(message, view.getWidth() / 2f, view.getHeight() / 2f, paint);
    }

    private int drawLegend(Canvas canvas, ChartData data, ChartStyle style, float baseline) {
        List<ChartSeries> series = data.getSeries();
        boolean hasLabels = false;
        for (ChartSeries item : series) if (!item.getLabel().isEmpty()) hasLabels = true;
        if (!hasLabels) return 0;
        configureText(style, 9, style.getSecondaryText(), Paint.Align.LEFT, Paint.Style.FILL);
        float x = style.dp(2);
        float y = baseline;
        float maxRight = canvas.getWidth() - style.dp(4);
        int rows = 1;
        for (int i = 0; i < series.size(); i++) {
            String label = series.get(i).getLabel();
            if (label.isEmpty()) continue;
            float required = style.dp(19) + paint.measureText(label) + style.dp(14);
            if (x > style.dp(2) && x + required > maxRight) {
                x = style.dp(2);
                y += style.dp(14);
                rows++;
            }
            drawSeriesSample(canvas, style, i, x, y - style.dp(3), style.dp(12));
            x += style.dp(19);
            // Marker type 4 uses STROKE. Restore filled text before drawing the legend label.
            paint.setStyle(Paint.Style.FILL);
            paint.setPathEffect(null);
            paint.setColor(style.getSecondaryText());
            float labelWidth = Math.max(0f, maxRight - x - style.dp(14));
            String visibleLabel = fitText(label, labelWidth);
            canvas.drawText(visibleLabel, x, y, paint);
            x += paint.measureText(visibleLabel) + style.dp(14);
        }
        return rows;
    }

    private void calculateAxisRange(ChartData data) {
        if (data.hasAxisBounds()) {
            axisMin = data.getAxisMin();
            axisMax = data.getAxisMax();
            return;
        }
        double minimum = 0d;
        double maximum = 0d;
        for (ChartSeries item : data.getSeries()) {
            double[] values = item.getValues();
            for (double value : values) {
                if (!Double.isFinite(value)) continue;
                minimum = Math.min(minimum, value);
                maximum = Math.max(maximum, value);
            }
        }
        if (data.getType() == ChartData.Type.STACKED_BAR) {
            int count = data.getPointCount();
            minimum = 0d;
            maximum = 0d;
            for (int index = 0; index < count; index++) {
                double positive = 0d;
                double negative = 0d;
                for (ChartSeries item : data.getSeries()) {
                    double value = item.valueAt(index);
                    if (!Double.isFinite(value)) continue;
                    if (value >= 0d) positive += value; else negative += value;
                }
                maximum = Math.max(maximum, positive);
                minimum = Math.min(minimum, negative);
            }
        }
        double range = maximum - minimum;
        if (range <= 0d || !Double.isFinite(range)) range = Math.max(1d, Math.abs(maximum));
        double padding = range * 0.10d;
        if (minimum >= 0d) minimum = 0d; else minimum -= padding;
        maximum = maximum <= 0d ? maximum + padding : maximum + padding;
        if (maximum <= minimum) maximum = minimum + 1d;
        axisMin = minimum;
        axisMax = maximum;
    }


    private float calculateLatestValueArea(View view, ChartData data, ChartStyle style) {
        if (!data.shouldShowLatestValues()) return 0f;
        configureText(style, 9, style.getPrimaryText(), Paint.Align.LEFT, Paint.Style.FILL);
        float widest = 0f;
        for (ChartSeries item : data.getSeries()) {
            double latest = latestFiniteValue(item);
            if (Double.isFinite(latest)) {
                widest = Math.max(widest, paint.measureText(
                        data.getFormatter().formatValue(view.getContext(), latest)));
            }
        }
        // Reserve space for the marker, value text, badge padding and connector.
        return widest <= 0f ? 0f : Math.min(view.getWidth() * 0.34f, widest + style.dp(32));
    }

    private void drawLatestValueLabels(Canvas canvas, View view, ChartData data, ChartStyle style) {
        if (!data.shouldShowLatestValues()) return;

        final float boxHeight = style.dp(15);
        final float horizontalPadding = style.dp(4);
        final float markerSlot = style.dp(8);
        final float labelLeft = graphRight + style.dp(8);
        final float maximumBoxWidth = Math.max(0f,
                view.getWidth() - labelLeft - style.dp(4));
        final float topLimit = graphTop + boxHeight / 2f + style.dp(1);
        final float bottomLimit = graphBottom - boxHeight / 2f - style.dp(1);
        List<LatestValueLabel> labels = new ArrayList<>();

        for (int seriesIndex = 0; seriesIndex < data.getSeries().size(); seriesIndex++) {
            ChartSeries item = data.getSeries().get(seriesIndex);
            int latestIndex = latestFiniteIndex(item);
            if (latestIndex < 0) continue;

            double value = item.valueAt(latestIndex);
            String text = data.getFormatter().formatValue(view.getContext(), value);
            configureText(style, 9, style.getSeriesColor(seriesIndex), Paint.Align.LEFT, Paint.Style.FILL);
            float boxWidth = Math.min(maximumBoxWidth,
                    paint.measureText(text) + horizontalPadding * 2f + markerSlot);
            if (boxWidth <= markerSlot + horizontalPadding * 2f) continue;

            LatestValueLabel label = new LatestValueLabel();
            label.seriesIndex = seriesIndex;
            label.text = text;
            label.boxWidth = boxWidth;
            label.pointX = xForIndex(latestIndex, data, style);
            label.pointY = clamp(yForValue(value), graphTop, graphBottom);
            label.labelY = label.pointY;
            labels.add(label);
        }
        if (labels.isEmpty()) return;

        // Preserve endpoint order so the leader lines never cross. Each badge is moved only
        // as far as needed, while reserving room for all remaining badges inside the plot.
        Collections.sort(labels, new Comparator<LatestValueLabel>() {
            @Override
            public int compare(LatestValueLabel first, LatestValueLabel second) {
                return Float.compare(first.pointY, second.pointY);
            }
        });
        float minimumSeparation = boxHeight + style.dp(3);
        float availableHeight = Math.max(0f, bottomLimit - topLimit);
        if (labels.size() > 1 && minimumSeparation * (labels.size() - 1) > availableHeight) {
            minimumSeparation = availableHeight / (labels.size() - 1);
        }
        for (int i = 0; i < labels.size(); i++) {
            LatestValueLabel label = labels.get(i);
            float lowerBound = i == 0 ? topLimit
                    : labels.get(i - 1).labelY + minimumSeparation;
            float upperBound = bottomLimit - (labels.size() - 1 - i) * minimumSeparation;
            label.labelY = clamp(label.pointY, lowerBound, upperBound);
        }

        // Draw the fine, series-colored leaders first. A displaced badge is therefore visibly
        // connected to its own line endpoint instead of appearing to belong to another series.
        for (LatestValueLabel label : labels) {
            drawLatestValueLeader(canvas, style, label, labelLeft);
        }

        for (LatestValueLabel label : labels) {
            rect.set(labelLeft, label.labelY - boxHeight / 2f,
                    labelLeft + label.boxWidth, label.labelY + boxHeight / 2f);
            paint.setColor(style.getBackground());
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(rect, style.dp(2), style.dp(2), paint);
            paint.setColor(style.getSeriesColor(label.seriesIndex));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(style.dp(0.8f));
            canvas.drawRoundRect(rect, style.dp(2), style.dp(2), paint);

            // Repeat the same marker shape used by this series in the chart and legend.
            drawMarker(canvas, style, label.seriesIndex,
                    rect.left + horizontalPadding + markerSlot / 2f,
                    label.labelY, style.dp(2.2f));
            configureText(style, 9, style.getSeriesColor(label.seriesIndex),
                    Paint.Align.LEFT, Paint.Style.FILL);
            float textWidth = Math.max(0f, label.boxWidth - horizontalPadding * 2f - markerSlot);
            canvas.drawText(fitText(label.text, textWidth),
                    rect.left + horizontalPadding + markerSlot,
                    label.labelY + style.sp(3), paint);
        }
    }

    private void drawLatestValueLeader(Canvas canvas, ChartStyle style,
                                       LatestValueLabel label, float labelLeft) {
        float endX = labelLeft;
        float startX = Math.min(label.pointX + style.dp(2.5f), endX - style.dp(2));
        Path leader = new Path();
        leader.moveTo(startX, label.pointY);
        if (Math.abs(label.labelY - label.pointY) > style.dp(1)) {
            float bendX = Math.min(endX - style.dp(2), startX + style.dp(5));
            leader.lineTo(bendX, label.pointY);
            leader.lineTo(endX, label.labelY);
        } else {
            leader.lineTo(endX, label.labelY);
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(style.dp(0.75f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setPathEffect(null);
        paint.setColor(style.getSeriesColor(label.seriesIndex));
        canvas.drawPath(leader, paint);
    }

    private static final class LatestValueLabel {
        int seriesIndex;
        String text;
        float boxWidth;
        float pointX;
        float pointY;
        float labelY;
    }

    private double latestFiniteValue(ChartSeries series) {
        int index = latestFiniteIndex(series);
        return index < 0 ? Double.NaN : series.valueAt(index);
    }

    private int latestFiniteIndex(ChartSeries series) {
        for (int index = series.size() - 1; index >= 0; index--) {
            if (Double.isFinite(series.valueAt(index))) return index;
        }
        return -1;
    }

    private void drawGrid(Canvas canvas, ChartStyle style) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(style.dp(0.7f));
        paint.setColor(style.getGrid());
        float height = graphBottom - graphTop;
        float width = graphRight - graphLeft;
        for (int tick = 0; tick <= AXIS_INTERVALS; tick++) {
            float y = graphBottom - height * tick / AXIS_INTERVALS;
            canvas.drawLine(graphLeft, y, graphRight, y, paint);
        }
        for (int tick = 0; tick <= AXIS_INTERVALS; tick++) {
            float x = graphLeft + width * tick / AXIS_INTERVALS;
            if (tick > 0 && tick < AXIS_INTERVALS) {
                canvas.drawLine(x, graphTop, x, graphBottom, paint);
            }
            canvas.drawLine(x, graphBottom, x, graphBottom + style.dp(4), paint);
        }
    }

    private void drawVerticalAxisLabels(Canvas canvas, View view, ChartData data, ChartStyle style) {
        configureText(style, 9, style.getSecondaryText(), Paint.Align.RIGHT, Paint.Style.FILL);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float labelRight = graphLeft - style.dp(6);
        float height = graphBottom - graphTop;
        for (int tick = 0; tick <= AXIS_INTERVALS; tick++) {
            float y = graphBottom - height * tick / AXIS_INTERVALS;
            float baseline = y - (metrics.ascent + metrics.descent) / 2f;
            canvas.drawText(fitText(formatAxis(data, view.getContext(), axisValue(tick)),
                    axisLabelWidth), labelRight, baseline, paint);
        }
    }

    private void drawSeries(Canvas canvas, ChartData data, ChartStyle style) {
        switch (data.getType()) {
            case GROUPED_BAR:
                drawGroupedBars(canvas, data, style);
                break;
            case STACKED_BAR:
                drawStackedBars(canvas, data, style);
                break;
            case SCATTER:
                drawScatter(canvas, data, style);
                break;
            case AREA:
                drawLines(canvas, data, style, true, false);
                break;
            case STEP_LINE:
                drawLines(canvas, data, style, false, true);
                break;
            case LINE:
            case TIME_SERIES:
            default:
                drawLines(canvas, data, style, false, false);
                break;
        }
    }

    private void drawLines(Canvas canvas, ChartData data, ChartStyle style,
                           boolean area, boolean step) {
        List<ChartSeries> series = data.getSeries();
        for (int seriesIndex = 0; seriesIndex < series.size(); seriesIndex++) {
            ChartSeries line = series.get(seriesIndex);
            Path path = new Path();
            Path fill = new Path();
            boolean started = false;
            float previousX = 0f;
            float previousY = 0f;
            float baseline = yForValue(Math.max(axisMin, Math.min(axisMax, 0d)));
            int pointCount = line.size();
            for (int index = 0; index < pointCount; index++) {
                double value = line.valueAt(index);
                if (!Double.isFinite(value)) {
                    if (area && started) {
                        fill.lineTo(previousX, baseline);
                        fill.close();
                        paint.setStyle(Paint.Style.FILL);
                        paint.setColor(withAlpha(style.getSeriesColor(seriesIndex), 46));
                        canvas.drawPath(fill, paint);
                        fill = new Path();
                    }
                    started = false;
                    continue;
                }
                float x = xForIndex(index, data, style);
                float y = yForValue(value);
                if (!started) {
                    path.moveTo(x, y);
                    if (area) {
                        fill.moveTo(x, baseline);
                        fill.lineTo(x, y);
                    }
                    started = true;
                } else {
                    if (step) {
                        path.lineTo(x, previousY);
                        path.lineTo(x, y);
                    } else {
                        path.lineTo(x, y);
                    }
                    if (area) fill.lineTo(x, y);
                }
                previousX = x;
                previousY = y;
            }
            if (area && started) {
                fill.lineTo(previousX, baseline);
                fill.close();
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(style.getSeriesColor(seriesIndex), 46));
                canvas.drawPath(fill, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(style.dp(2.2f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(style.getSeriesColor(seriesIndex));
            paint.setPathEffect(seriesPathEffect(seriesIndex, style));
            canvas.drawPath(path, paint);
            paint.setPathEffect(null);
            drawMarkers(canvas, line, seriesIndex, data, style);
        }
    }

    private void drawMarkers(Canvas canvas, ChartSeries line, int seriesIndex,
                             ChartData data, ChartStyle style) {
        int count = line.size();
        int step = count > 18 ? Math.max(1, count / 9) : 1;
        for (int index = 0; index < count; index += step) {
            double value = line.valueAt(index);
            if (!Double.isFinite(value)) continue;
            drawMarker(canvas, style, seriesIndex, xForIndex(index, data, style),
                    yForValue(value), style.dp(2.5f));
        }
    }

    private void drawScatter(Canvas canvas, ChartData data, ChartStyle style) {
        List<ChartSeries> series = data.getSeries();
        for (int seriesIndex = 0; seriesIndex < series.size(); seriesIndex++) {
            ChartSeries item = series.get(seriesIndex);
            for (int index = 0; index < item.size(); index++) {
                double value = item.valueAt(index);
                if (!Double.isFinite(value)) continue;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(style.getSeriesColor(seriesIndex));
                drawMarker(canvas, style, seriesIndex, xForIndex(index, data, style),
                        yForValue(value), style.dp(3.1f));
            }
        }
    }

    private void drawGroupedBars(Canvas canvas, ChartData data, ChartStyle style) {
        int count = data.getPointCount();
        int seriesCount = Math.max(1, data.getSeries().size());
        float groupWidth = (graphRight - graphLeft) / Math.max(1, count);
        float totalBarWidth = Math.min(groupWidth * 0.78f, style.dp(34));
        float barWidth = Math.max(style.dp(2), totalBarWidth / seriesCount);
        float zeroY = yForValue(Math.max(axisMin, Math.min(axisMax, 0d)));
        for (int index = 0; index < count; index++) {
            float center = graphLeft + groupWidth * (index + 0.5f);
            float start = center - barWidth * seriesCount / 2f;
            for (int s = 0; s < data.getSeries().size(); s++) {
                double value = data.getSeries().get(s).valueAt(index);
                if (!Double.isFinite(value)) continue;
                float y = yForValue(value);
                rect.set(start + s * barWidth + style.dp(1), Math.min(y, zeroY),
                        start + (s + 1) * barWidth - style.dp(1), Math.max(y, zeroY));
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(style.getSeriesColor(s));
                canvas.drawRoundRect(rect, style.dp(2), style.dp(2), paint);
            }
        }
    }

    private void drawStackedBars(Canvas canvas, ChartData data, ChartStyle style) {
        int count = data.getPointCount();
        float groupWidth = (graphRight - graphLeft) / Math.max(1, count);
        float barWidth = Math.min(groupWidth * 0.68f, style.dp(28));
        for (int index = 0; index < count; index++) {
            float center = graphLeft + groupWidth * (index + 0.5f);
            double positive = 0d;
            double negative = 0d;
            for (int s = 0; s < data.getSeries().size(); s++) {
                double value = data.getSeries().get(s).valueAt(index);
                if (!Double.isFinite(value)) continue;
                double start = value >= 0d ? positive : negative;
                double end = start + value;
                if (value >= 0d) positive = end; else negative = end;
                float top = yForValue(Math.max(start, end));
                float bottom = yForValue(Math.min(start, end));
                rect.set(center - barWidth / 2f, top, center + barWidth / 2f, bottom);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(style.getSeriesColor(s));
                canvas.drawRoundRect(rect, style.dp(2), style.dp(2), paint);
            }
        }
    }

    private void drawXAxisLabels(Canvas canvas, View view, ChartData data, ChartStyle style) {
        int count = data.getPointCount();
        if (count <= 0) return;
        configureText(style, 9, style.getSecondaryText(), Paint.Align.CENTER, Paint.Style.FILL);
        long start = data.getRangeStartMillis();
        long end = data.getRangeEndMillis();
        if (data.hasTimestamps() && end > start) {
            long span = end - start;
            String[] labels = new String[AXIS_INTERVALS + 1];
            float widestLabel = 0f;
            for (int tick = 0; tick <= AXIS_INTERVALS; tick++) {
                long time = start + span * tick / AXIS_INTERVALS;
                labels[tick] = data.getFormatter().formatAxisTime(
                        view.getContext(), data, time, false);
                widestLabel = Math.max(widestLabel, paint.measureText(labels[tick]));
            }

            float plotWidth = graphRight - graphLeft;
            float minimumGap = style.dp(5);
            boolean compactLabels = plotWidth < widestLabel * 2f + minimumGap;
            if (compactLabels) {
                widestLabel = 0f;
                for (int tick = 0; tick <= AXIS_INTERVALS; tick++) {
                    long time = start + span * tick / AXIS_INTERVALS;
                    labels[tick] = data.getFormatter().formatAxisTime(
                            view.getContext(), data, time, true);
                    widestLabel = Math.max(widestLabel, paint.measureText(labels[tick]));
                }
            }

            boolean[] visibleTicks = new boolean[AXIS_INTERVALS + 1];
            if (compactLabels) {
                visibleTicks[0] = true;
                visibleTicks[AXIS_INTERVALS] = true;
                float endpointWidth = paint.measureText(labels[0])
                        + paint.measureText(labels[AXIS_INTERVALS]) + minimumGap;
                if (endpointWidth > plotWidth) visibleTicks[AXIS_INTERVALS] = false;
            } else if (plotWidth >= (widestLabel + minimumGap) * AXIS_INTERVALS) {
                for (int tick = 0; tick <= AXIS_INTERVALS; tick++) visibleTicks[tick] = true;
            } else if (plotWidth >= (widestLabel + minimumGap) * 2f) {
                visibleTicks[0] = true;
                visibleTicks[AXIS_INTERVALS / 2] = true;
                visibleTicks[AXIS_INTERVALS] = true;
            } else {
                visibleTicks[0] = true;
                visibleTicks[AXIS_INTERVALS] = true;
                float endpointWidth = paint.measureText(labels[0])
                        + paint.measureText(labels[AXIS_INTERVALS]) + minimumGap;
                if (endpointWidth > plotWidth) visibleTicks[AXIS_INTERVALS] = false;
            }

            for (int tick = 0; tick <= AXIS_INTERVALS; tick++) {
                if (!visibleTicks[tick]) continue;
                long time = start + span * tick / AXIS_INTERVALS;
                float x = graphLeft + plotWidth * tick / AXIS_INTERVALS;
                setAxisTextAlignment(tick);
                String label = labels[tick];
                if (!label.isEmpty()) canvas.drawText(label, x,
                        view.getHeight() - style.dp(5), paint);
            }
            return;
        }

        int previousIndex = -1;
        for (int tick = 0; tick <= AXIS_INTERVALS; tick++) {
            int index = Math.round(tick * (count - 1f) / AXIS_INTERVALS);
            if (index < 0 || index >= count || index == previousIndex) continue;
            previousIndex = index;
            float x = xForIndex(index, data, style);
            setAxisTextAlignment(tick);
            String label = data.getFormatter().formatX(view.getContext(), data, index, false);
            if (!label.isEmpty()) canvas.drawText(fitText(label, style.dp(58)), x,
                    view.getHeight() - style.dp(5), paint);
        }
    }

    private void setAxisTextAlignment(int tick) {
        if (tick == 0) paint.setTextAlign(Paint.Align.LEFT);
        else if (tick == AXIS_INTERVALS) paint.setTextAlign(Paint.Align.RIGHT);
        else paint.setTextAlign(Paint.Align.CENTER);
    }

    private void drawDonut(Canvas canvas, View view, ChartData data, ChartStyle style) {
        if (data.getSeries().isEmpty()) return;
        ChartSeries values = data.getSeries().get(0);
        double[] amounts = values.getValues();
        String[] labels = data.getLabels();
        double total = 0d;
        for (double value : amounts) if (Double.isFinite(value)) total += Math.max(0d, value);
        float centerX = view.getWidth() * 0.30f;
        float centerY = view.getHeight() * 0.49f;
        float radius = Math.min(style.dp(67), view.getHeight() * 0.34f);
        rect.set(centerX - radius, centerY - radius, centerX + radius, centerY + radius);
        float start = -90f;
        if (total > 0d) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(style.dp(22));
            paint.setStrokeCap(Paint.Cap.BUTT);
            for (int i = 0; i < amounts.length; i++) {
                double amount = Double.isFinite(amounts[i]) ? Math.max(0d, amounts[i]) : 0d;
                float sweep = (float) (amount / total * 360d);
                paint.setColor(style.getSeriesColor(i));
                canvas.drawArc(rect, start, sweep, false, paint);
                start += sweep;
            }
        }
        configureText(style, 9, style.getSecondaryText(), Paint.Align.CENTER, Paint.Style.FILL);
        canvas.drawText(data.getCenterLabel(), centerX, centerY - style.dp(5), paint);
        configureText(style, 12, style.getPrimaryText(), Paint.Align.CENTER, Paint.Style.FILL);
        canvas.drawText(data.getFormatter().formatValue(view.getContext(), total),
                centerX, centerY + style.dp(13), paint);

        float legendX = view.getWidth() * 0.57f;
        int count = Math.max(amounts.length, labels.length);
        float rowHeight = Math.min(style.dp(21), (view.getHeight() - style.dp(12))
                / Math.max(1, count));
        float y = (view.getHeight() - rowHeight * count) / 2f + rowHeight * 0.68f;
        float maxTextWidth = view.getWidth() - legendX - style.dp(8);
        for (int i = 0; i < count; i++) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(style.getSeriesColor(i));
            canvas.drawCircle(legendX, y - style.dp(3), style.dp(4), paint);
            String name = i < labels.length ? labels[i] : "";
            double amount = i < amounts.length && Double.isFinite(amounts[i]) ? amounts[i] : 0d;
            configureText(style, 9, style.getPrimaryText(), Paint.Align.LEFT, Paint.Style.FILL);
            canvas.drawText(fitText(name, Math.max(style.dp(20), maxTextWidth - style.dp(40))),
                    legendX + style.dp(10), y, paint);
            configureText(style, 9, style.getSecondaryText(), Paint.Align.RIGHT, Paint.Style.FILL);
            canvas.drawText(fitText(data.getFormatter().formatValue(view.getContext(), amount),
                    maxTextWidth * 0.55f), view.getWidth() - style.dp(7), y, paint);
            y += rowHeight;
        }
    }

    private void drawSelection(Canvas canvas, View view, ChartData data, ChartStyle style,
                               int selectedIndex, long selectedTimeMillis) {
        boolean hasFreeTimeSelection = data.hasTimestamps() && selectedTimeMillis > 0L
                && data.getRangeEndMillis() > data.getRangeStartMillis()
                && data.getTimeSelectionPolicy() == ChartData.TimeSelectionPolicy.PREVIOUS_OR_EQUAL;
        float x = hasFreeTimeSelection
                ? xForTime(selectedTimeMillis, data)
                : xForIndex(selectedIndex, data, style);
        if (x < graphLeft || x > graphRight) return;

        List<SelectionTooltipRow> rows = new ArrayList<>();
        for (int seriesIndex = 0;
             seriesIndex < data.getSeries().size() && rows.size() < MAX_TOOLTIP_SERIES;
             seriesIndex++) {
            ChartSeries series = data.getSeries().get(seriesIndex);
            double value = series.valueAt(selectedIndex);
            if (!Double.isFinite(value)) continue;
            String label = series.getLabel().isEmpty() ? "" : series.getLabel() + ": ";
            label += data.getFormatter().formatValue(view.getContext(), value);
            rows.add(new SelectionTooltipRow(seriesIndex, value, label));
        }

        String xLabel = hasFreeTimeSelection
                ? data.getFormatter().formatTime(view.getContext(), data, selectedTimeMillis, true)
                : data.getFormatter().formatX(view.getContext(), data, selectedIndex, true);
        float lineHeight = style.dp(13);
        float padding = style.dp(7);
        float horizontalMargin = style.dp(4);
        float availableWidth = Math.max(style.dp(40), view.getWidth() - horizontalMargin * 2f);

        // Measure the actual tooltip content instead of reserving a fixed fraction of the chart.
        configureText(style, 9, style.getPrimaryText(), Paint.Align.LEFT, Paint.Style.FILL);
        float contentWidth = paint.measureText(xLabel);
        for (SelectionTooltipRow row : rows) {
            contentWidth = Math.max(contentWidth, paint.measureText(row.label));
        }
        float boxWidth = Math.min(availableWidth,
                Math.max(style.dp(72), contentWidth + padding * 2f));
        float boxHeight = padding * 2f + lineHeight * (1 + rows.size());
        float boxLeft = clamp(x - boxWidth / 2f, horizontalMargin,
                view.getWidth() - boxWidth - horizontalMargin);
        float boxTop = graphTop + style.dp(2);

        // The selection cursor and selected data points belong to the chart layer.
        // Draw them first so the opaque tooltip surface covers them wherever they overlap.
        paint.setColor(style.getGrid());
        paint.setStrokeWidth(style.dp(1));
        paint.setStyle(Paint.Style.STROKE);
        paint.setPathEffect(null);
        canvas.drawLine(x, graphTop, x, graphBottom, paint);
        for (SelectionTooltipRow row : rows) {
            drawMarker(canvas, style, row.seriesIndex, x,
                    yForValue(row.value), style.dp(3.5f));
        }

        rect.set(boxLeft, boxTop, boxLeft + boxWidth, boxTop + boxHeight);
        paint.setColor(withAlpha(style.getBackground(), 255));
        paint.setStyle(Paint.Style.FILL);
        paint.setPathEffect(null);
        canvas.drawRoundRect(rect, style.dp(3), style.dp(3), paint);
        paint.setColor(style.getGrid());
        paint.setStyle(Paint.Style.STROKE);
        // Keep the tooltip outline as subtle as the value-label outlines.
        paint.setStrokeWidth(style.dp(0.8f));
        canvas.drawRoundRect(rect, style.dp(3), style.dp(3), paint);

        configureText(style, 9, style.getPrimaryText(), Paint.Align.LEFT, Paint.Style.FILL);
        float baseline = boxTop + padding + style.sp(9);
        float textWidth = Math.max(0f, boxWidth - padding * 2f);
        canvas.drawText(fitText(xLabel, textWidth), boxLeft + padding, baseline, paint);
        baseline += lineHeight;
        for (SelectionTooltipRow row : rows) {
            // Series colors distinguish rows, while FILL keeps even the plus-marker series
            // text readable after its marker has switched the shared Paint to STROKE.
            paint.setStyle(Paint.Style.FILL);
            paint.setPathEffect(null);
            paint.setColor(style.getSeriesColor(row.seriesIndex));
            canvas.drawText(fitText(row.label, textWidth), boxLeft + padding, baseline, paint);
            baseline += lineHeight;
        }
    }

    private static final class SelectionTooltipRow {
        final int seriesIndex;
        final double value;
        final String label;

        SelectionTooltipRow(int seriesIndex, double value, String label) {
            this.seriesIndex = seriesIndex;
            this.value = value;
            this.label = label;
        }
    }

    private void drawSeriesSample(Canvas canvas, ChartStyle style, int index,
                                  float x, float y, float length) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(style.dp(2));
        paint.setColor(style.getSeriesColor(index));
        paint.setPathEffect(seriesPathEffect(index, style));
        canvas.drawLine(x, y, x + length, y, paint);
        paint.setPathEffect(null);
        drawMarker(canvas, style, index, x + length / 2f, y, style.dp(2.2f));
    }

    private void drawMarker(Canvas canvas, ChartStyle style, int index,
                            float x, float y, float radius) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(style.getSeriesColor(index));
        switch (style.getSeriesMarker(index)) {
            case 1:
                canvas.drawRect(x - radius, y - radius, x + radius, y + radius, paint);
                break;
            case 2: {
                Path triangle = new Path();
                triangle.moveTo(x, y - radius);
                triangle.lineTo(x + radius, y + radius);
                triangle.lineTo(x - radius, y + radius);
                triangle.close();
                canvas.drawPath(triangle, paint);
                break;
            }
            case 3: {
                Path diamond = new Path();
                diamond.moveTo(x, y - radius);
                diamond.lineTo(x + radius, y);
                diamond.lineTo(x, y + radius);
                diamond.lineTo(x - radius, y);
                diamond.close();
                canvas.drawPath(diamond, paint);
                break;
            }
            case 4:
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(style.dp(1.2f), radius));
                canvas.drawLine(x - radius, y, x + radius, y, paint);
                canvas.drawLine(x, y - radius, x, y + radius, paint);
                break;
            default:
                canvas.drawCircle(x, y, radius, paint);
                break;
        }
    }

    private DashPathEffect seriesPathEffect(int index, ChartStyle style) {
        float[] pattern = style.getSeriesDashPattern(index);
        return pattern == null ? null : new DashPathEffect(pattern, 0f);
    }

    private float xForIndex(int index, ChartData data, ChartStyle style) {
        long time = data.timestampAt(index);
        if (data.hasTimestamps() && time > 0L
                && data.getRangeEndMillis() > data.getRangeStartMillis()) {
            return xForTime(time, data);
        }
        int count = Math.max(1, data.getPointCount());
        return graphLeft + (graphRight - graphLeft) * index / Math.max(1f, count - 1f);
    }

    private float xForTime(long timeMillis, ChartData data) {
        long start = data.getRangeStartMillis();
        long end = data.getRangeEndMillis();
        if (end <= start) return graphLeft;
        double fraction = Math.max(0d, Math.min(1d,
                (timeMillis - start) / (double) (end - start)));
        return graphLeft + (float) fraction * (graphRight - graphLeft);
    }

    private float yForValue(double value) {
        double range = Math.max(0.0000001d, axisMax - axisMin);
        double fraction = Math.max(0d, Math.min(1d, (value - axisMin) / range));
        return graphBottom - (float) fraction * (graphBottom - graphTop);
    }

    private double axisValue(int tick) {
        return axisMin + (axisMax - axisMin) * tick / AXIS_INTERVALS;
    }

    private String formatAxis(ChartData data, android.content.Context context, double value) {
        return data.getFormatter().formatAxis(context, value);
    }

    private void configureText(ChartStyle style, float size, int color,
                               Paint.Align align, Paint.Style paintStyle) {
        paint.setTypeface(android.graphics.Typeface.DEFAULT);
        paint.setTextSize(style.sp(size));
        paint.setColor(color);
        paint.setTextAlign(align);
        paint.setStyle(paintStyle);
    }

    private boolean hasValueAt(ChartData data, int index) {
        for (ChartSeries line : data.getSeries()) {
            if (Double.isFinite(line.valueAt(index))) return true;
        }
        return false;
    }

    private String fitText(String value, float maxWidth) {
        if (value == null || maxWidth <= 0f) return "";
        if (paint.measureText(value) <= maxWidth) return value;
        int end = value.length();
        while (end > 0 && paint.measureText(value, 0, end) + paint.measureText("…") > maxWidth) end--;
        return end <= 0 ? "" : value.substring(0, end) + "…";
    }

    private float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00ffffff) | ((alpha & 0xff) << 24);
    }
}
