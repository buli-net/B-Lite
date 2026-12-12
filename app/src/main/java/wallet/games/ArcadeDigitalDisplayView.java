package wallet.games;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

/** Theme-aware seven-segment LCD number used by the shared handheld status panel. */
public final class ArcadeDigitalDisplayView extends View {
    private static final int[][] DIGIT_SEGMENTS = {
            {1, 1, 1, 1, 1, 1, 0},
            {0, 1, 1, 0, 0, 0, 0},
            {1, 1, 0, 1, 1, 0, 1},
            {1, 1, 1, 1, 0, 0, 1},
            {0, 1, 1, 0, 0, 1, 1},
            {1, 0, 1, 1, 0, 1, 1},
            {1, 0, 1, 1, 1, 1, 1},
            {1, 1, 1, 0, 0, 0, 0},
            {1, 1, 1, 1, 1, 1, 1},
            {1, 1, 1, 1, 0, 1, 1}
    };

    private final Paint paint = new Paint();
    private int digitCount = 1;
    private int value;
    private int primary;
    private int secondary;

    public ArcadeDigitalDisplayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        resolveColors();
    }

    public void setDigitCount(int count) {
        digitCount = Math.max(1, Math.min(10, count));
        invalidate();
    }

    public void setValue(int nextValue) {
        int safeValue = Math.max(0, nextValue);
        if (value == safeValue) return;
        value = safeValue;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        resolveColors();
        float density = getResources().getDisplayMetrics().density;
        float availableHeight = Math.max(0, getHeight() - 4 * density);
        float gap = density * 1.5f;
        float digitWidth = Math.min(availableHeight * 0.56f,
                (getWidth() - gap * (digitCount - 1)) / digitCount);
        if (digitWidth <= 0) return;
        float digitHeight = Math.min(availableHeight, digitWidth * 1.82f);
        float totalWidth = digitWidth * digitCount + gap * (digitCount - 1);
        float startX = (getWidth() - totalWidth) / 2f;
        float top = (getHeight() - digitHeight) / 2f;
        String digits = Integer.toString(value);
        if (digits.length() > digitCount) digits = digits.substring(digits.length() - digitCount);
        int leadingBlankCount = digitCount - digits.length();
        float thickness = Math.max(density, Math.min(digitWidth, digitHeight) * 0.12f);
        int[] noActiveSegments = new int[7];

        for (int index = 0; index < digitCount; index++) {
            int digit = index < leadingBlankCount ? 0 : digits.charAt(index - leadingBlankCount) - '0';
            int[] activeSegments = index < leadingBlankCount ? noActiveSegments : DIGIT_SEGMENTS[digit];
            float left = startX + index * (digitWidth + gap);
            drawDigit(canvas, left, top, digitWidth, digitHeight, thickness, activeSegments);
        }
    }

    private void drawDigit(Canvas canvas, float left, float top, float width, float height,
                           float thickness, int[] activeSegments) {
        float middle = top + height / 2f;
        float horizontalStart = left + thickness * 0.75f;
        float horizontalEnd = left + width - thickness * 0.75f;
        float upperTop = top + thickness * 0.65f;
        float upperBottom = middle - thickness * 0.45f;
        float lowerTop = middle + thickness * 0.45f;
        float lowerBottom = top + height - thickness * 0.65f;

        float[][] segments = {
                {horizontalStart, top, horizontalEnd, top + thickness},
                {left + width - thickness, upperTop, left + width, upperBottom},
                {left + width - thickness, lowerTop, left + width, lowerBottom},
                {horizontalStart, middle - thickness / 2f, horizontalEnd, middle + thickness / 2f},
                {left, lowerTop, left + thickness, lowerBottom},
                {left, upperTop, left + thickness, upperBottom},
                {horizontalStart, top + height - thickness, horizontalEnd, top + height}
        };

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(secondary, 22));
        for (float[] segment : segments) {
            canvas.drawRect(segment[0], segment[1], segment[2], segment[3], paint);
        }
        paint.setColor(primary);
        for (int index = 0; index < activeSegments.length; index++) {
            if (activeSegments[index] == 1) {
                float[] segment = segments[index];
                canvas.drawRect(segment[0], segment[1], segment[2], segment[3], paint);
            }
        }
    }

    private void resolveColors() {
        primary = themeColor(android.R.attr.textColorPrimary);
        secondary = themeColor(android.R.attr.textColorSecondary);
    }

    private int themeColor(int attribute) {
        TypedValue value = new TypedValue();
        if (getContext().getTheme().resolveAttribute(attribute, value, true)) {
            if (value.resourceId != 0) {
                try {
                    ColorStateList colors = getResources().getColorStateList(value.resourceId, getContext().getTheme());
                    return colors.getDefaultColor();
                } catch (RuntimeException ignored) { }
            }
            if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                return value.data;
            }
        }
        return Color.BLACK;
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }
}
