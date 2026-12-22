package wallet.ui.chart;

import android.content.Context;
import android.graphics.Color;
import android.util.TypedValue;

/** Single theme-aware design system for chart geometry, colors, typography and series styles. */
public final class ChartStyle {
    private final int primaryText;
    private final int secondaryText;
    private final int accent;
    private final int grid;
    private final int background;
    private final int[] palette;
    private final float density;
    private final float scaledDensity;
    private static final int[] MARKERS = {0, 1, 2, 3, 4};
    private static final float[][] DASH_PATTERNS = {
            null, {6f, 3f}, {2f, 3f}, {7f, 2f, 2f, 2f},
            {7f, 2f, 2f, 2f, 2f, 2f}
    };

    private ChartStyle(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;
        primaryText = resolve(context, android.R.attr.textColorPrimary, 0xff000000);
        secondaryText = resolve(context, android.R.attr.textColorSecondary, primaryText);
        accent = resolve(context, android.R.attr.colorControlActivated,
                resolve(context, android.R.attr.colorAccent, primaryText));
        grid = withAlpha(secondaryText, 58);
        background = resolve(context, android.R.attr.colorBackground, 0xffffffff);
        int control = resolve(context, android.R.attr.colorControlNormal, secondaryText);
        palette = new int[]{accent, control, blend(accent, primaryText, 0.34f),
                blend(control, secondaryText, 0.30f), blend(accent, secondaryText, 0.58f),
                blend(control, primaryText, 0.52f), blend(accent, control, 0.50f),
                blend(primaryText, secondaryText, 0.45f)};
    }

    public static ChartStyle from(Context context) { return new ChartStyle(context); }

    public int getPrimaryText() { return primaryText; }
    public int getSecondaryText() { return secondaryText; }
    public int getAccent() { return accent; }
    public int getGrid() { return grid; }
    public int getBackground() { return background; }
    public int getSeriesColor(int index) { return palette[Math.floorMod(index, palette.length)]; }
    public int getSeriesMarker(int index) { return MARKERS[Math.floorMod(index, MARKERS.length)]; }
    public float[] getSeriesDashPattern(int index) {
        float[] pattern = DASH_PATTERNS[Math.floorMod(index, DASH_PATTERNS.length)];
        if (pattern == null) return null;
        float[] scaled = pattern.clone();
        for (int i = 0; i < scaled.length; i++) scaled[i] = dp(scaled[i]);
        return scaled;
    }
    public float dp(float value) { return value * density; }
    public float sp(float value) { return value * scaledDensity; }

    private static int resolve(Context context, int attribute, int fallback) {
        TypedValue value = new TypedValue();
        if (!context.getTheme().resolveAttribute(attribute, value, true)) return fallback;
        if (value.resourceId != 0) {
            try { return context.getResources().getColor(value.resourceId, context.getTheme()); }
            catch (RuntimeException ignored) { return fallback; }
        }
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= TypedValue.TYPE_LAST_COLOR_INT) return value.data;
        return fallback;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00ffffff) | ((alpha & 0xff) << 24);
    }

    private static int blend(int from, int to, float amount) {
        float inverse = 1f - amount;
        return Color.rgb(Math.round(Color.red(from) * inverse + Color.red(to) * amount),
                Math.round(Color.green(from) * inverse + Color.green(to) * amount),
                Math.round(Color.blue(from) * inverse + Color.blue(to) * amount));
    }
}
