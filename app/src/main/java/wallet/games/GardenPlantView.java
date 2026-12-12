package wallet.games;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

/**
 * Theme-aware Canvas rendering for the garden plant.
 * Every hue comes from the active app theme; lighter/darker tones are derived
 * from those theme colors rather than introducing a separate game palette.
 */
public final class GardenPlantView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();

    private int backgroundColor;
    private int primaryTextColor;
    private int secondaryTextColor;
    private int accentColor;
    private int leafDarkColor;
    private int leafLightColor;
    private int leafDetailColor;
    private int soilColor;
    private int soilEdgeColor;
    private int rootColor;

    private boolean planted;
    private int stage;
    private int progress;
    private long animationStart;

    public GardenPlantView(Context context) {
        super(context);
        initialize();
    }

    public GardenPlantView(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public GardenPlantView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    private void initialize() {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        resolveThemeColors();
        animationStart = SystemClock.uptimeMillis();
    }

    public void setPlantState(boolean hasPlant, int growthStage, int growthPercent) {
        planted = hasPlant;
        stage = Math.max(0, Math.min(5, growthStage));
        progress = Math.max(0, Math.min(100, growthPercent));
        resolveThemeColors();
        invalidate();
    }

    private void resolveThemeColors() {
        backgroundColor = resolveColor(android.R.attr.colorBackground, Color.TRANSPARENT);
        primaryTextColor = resolveColor(android.R.attr.textColorPrimary, Color.BLACK);
        secondaryTextColor = resolveColor(android.R.attr.textColorSecondary, primaryTextColor);
        accentColor = resolveColor(androidx.appcompat.R.attr.colorAccent, secondaryTextColor);
        int controlColor = resolveColor(androidx.appcompat.R.attr.colorControlNormal,
                secondaryTextColor);

        // Use only existing theme roles. The garden does not define its own palette.
        leafDarkColor = blendColors(scaleColor(accentColor, 0.58f), controlColor, 0.12f);
        leafLightColor = blendColors(accentColor, primaryTextColor, 0.22f);
        leafDetailColor = blendColors(accentColor, controlColor, 0.30f);
        soilColor = blendColors(backgroundColor, secondaryTextColor, 0.17f);
        soilEdgeColor = blendColors(backgroundColor, secondaryTextColor, 0.29f);
        rootColor = blendColors(leafDarkColor, soilEdgeColor, 0.20f);
    }

    private int resolveColor(int attribute, int fallback) {
        TypedValue value = new TypedValue();
        if (!getContext().getTheme().resolveAttribute(attribute, value, true)) return fallback;
        if (value.resourceId != 0) {
            try {
                ColorStateList colors = getResources().getColorStateList(
                        value.resourceId, getContext().getTheme());
                return colors.getDefaultColor();
            } catch (RuntimeException ignored) {
                return fallback;
            }
        }
        if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= TypedValue.TYPE_LAST_COLOR_INT) return value.data;
        return fallback;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) return;

        canvas.drawColor(backgroundColor);
        float centerX = width * 0.5f;
        float groundY = height * 0.78f;
        drawGardenBed(canvas, centerX, groundY, width);

        if (!planted) {
            drawSeed(canvas, centerX, groundY);
            return;
        }

        float growthFraction = progress / 100f;
        // Keep early growth visible without making a newly planted seed look mature.
        float scale = 0.27f + 0.73f * (float) Math.sqrt(growthFraction);
        float availableWidthScale = Math.min(1f, (width * 0.43f) / 190f);
        float availableHeightScale = Math.min(1f, (height * 0.68f) / 390f);
        scale *= Math.min(availableWidthScale, availableHeightScale);

        long animationTime = SystemClock.uptimeMillis();
        float sway = (float) Math.sin((animationTime - animationStart) / 1150.0) * 1.15f;

        canvas.save();
        canvas.translate(centerX, groundY + 1f);
        canvas.scale(scale, scale);

        if (stage >= 2) {
            drawRoots(canvas);
            drawRootSoilCap(canvas);
        } else {
            drawSmallRoot(canvas);
        }

        canvas.save();
        canvas.rotate(sway, 0f, -35f);
        if (stage == 1) {
            drawSeedling(canvas);
        } else {
            drawPlant(canvas, stage >= 5);
        }
        canvas.restore();
        canvas.restore();

        if (stage >= 5) drawMatureSparkles(canvas, centerX, groundY, scale, animationTime);
        postInvalidateOnAnimation();
    }

    /**
     * A low, irregular planting patch. Its surface is a subtle tonal blend of the
     * active screen background and secondary foreground, so Light/Dark stay native.
     */
    private void drawGardenBed(Canvas canvas, float centerX, float groundY, float width) {
        float halfWidth = Math.min(width * 0.34f, dp(148f));
        float top = groundY - dp(12f);
        float lower = groundY + dp(28f);

        // Soft contact shadow joins the plant to the ground without a long grey bar.
        oval.set(centerX - halfWidth * 0.78f, groundY + dp(1f),
                centerX + halfWidth * 0.78f, groundY + dp(31f));
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(soilEdgeColor, 38));
        canvas.drawOval(oval, paint);

        path.reset();
        path.moveTo(centerX - halfWidth, groundY + dp(9f));
        path.cubicTo(centerX - halfWidth * 0.94f, groundY - dp(1f),
                centerX - halfWidth * 0.56f, top, centerX - halfWidth * 0.12f, top + dp(2f));
        path.cubicTo(centerX + halfWidth * 0.28f, top - dp(3f),
                centerX + halfWidth * 0.78f, groundY - dp(2f), centerX + halfWidth, groundY + dp(10f));
        path.cubicTo(centerX + halfWidth * 0.78f, lower,
                centerX + halfWidth * 0.24f, lower + dp(2f), centerX - halfWidth * 0.12f, lower - dp(1f));
        path.cubicTo(centerX - halfWidth * 0.58f, lower + dp(1f),
                centerX - halfWidth * 0.90f, groundY + dp(22f), centerX - halfWidth, groundY + dp(9f));
        path.close();
        paint.setColor(withAlpha(soilColor, 210));
        canvas.drawPath(path, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(withAlpha(soilEdgeColor, 62));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);

        // Small, subdued surface marks make the bed feel like soil, not a UI divider.
        paint.setColor(withAlpha(soilEdgeColor, 50));
        canvas.drawCircle(centerX - halfWidth * 0.55f, groundY + dp(12f), dp(1.7f), paint);
        canvas.drawCircle(centerX + halfWidth * 0.49f, groundY + dp(17f), dp(1.4f), paint);
        canvas.drawCircle(centerX + halfWidth * 0.16f, groundY + dp(25f), dp(1.1f), paint);

        drawGrassTuft(canvas, centerX - halfWidth * 0.88f, groundY + dp(7f), dp(9f));
        drawGrassTuft(canvas, centerX + halfWidth * 0.88f, groundY + dp(7f), dp(9f));
    }

    /** Soft curved blades, deliberately not arrow-shaped marks. */
    private void drawGrassTuft(Canvas canvas, float x, float y, float size) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(1.25f));
        paint.setColor(withAlpha(leafDarkColor, 105));
        path.reset();
        path.moveTo(x, y);
        path.quadTo(x - size * 0.10f, y - size * 0.58f, x - size * 0.52f, y - size);
        canvas.drawPath(path, paint);
        path.reset();
        path.moveTo(x, y);
        path.quadTo(x + size * 0.08f, y - size * 0.82f, x + size * 0.05f, y - size * 1.12f);
        canvas.drawPath(path, paint);
        path.reset();
        path.moveTo(x, y);
        path.quadTo(x + size * 0.24f, y - size * 0.55f, x + size * 0.58f, y - size * 0.78f);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawSeed(Canvas canvas, float centerX, float groundY) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(accentColor);
        oval.set(centerX - dp(6f), groundY - dp(9f), centerX + dp(6f), groundY + dp(5f));
        canvas.drawOval(oval, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(withAlpha(leafDarkColor, 180));
        canvas.drawOval(oval, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawSmallRoot(Canvas canvas) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(2.6f);
        paint.setColor(withAlpha(rootColor, 150));
        path.reset();
        path.moveTo(0f, 0f);
        path.quadTo(-8f, 9f, -23f, 12f);
        canvas.drawPath(path, paint);
        path.reset();
        path.moveTo(0f, 0f);
        path.quadTo(8f, 9f, 23f, 12f);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawSeedling(Canvas canvas) {
        drawStemSegment(canvas, 0f, 4f, 0f, -111f, 7f);
        drawLeaf(canvas, -1f, -65f, -54f, -91f, 19f);
        drawLeaf(canvas, 1f, -78f, 52f, -105f, 19f);
        drawLeaf(canvas, 0f, -104f, 0f, -143f, 13f);
        drawLeafVein(canvas, -1f, -65f, -54f, -91f);
        drawLeafVein(canvas, 1f, -78f, 52f, -105f);
        drawLeafVein(canvas, 0f, -104f, 0f, -143f);
    }

    private void drawRoots(Canvas canvas) {
        // Four broad, shallow roots emerge from the crown and taper into the soil.
        // This avoids the thin, spider-like root spokes of the first iteration.
        drawRoot(canvas, -86f, 20f, 8f);
        drawRoot(canvas, -54f, 34f, 6f);
        drawRoot(canvas, 86f, 20f, 8f);
        drawRoot(canvas, 54f, 34f, 6f);
    }

    private void drawRoot(Canvas canvas, float endX, float endY, float width) {
        float direction = endX < 0f ? -1f : 1f;
        path.reset();
        path.moveTo(-width * 0.48f, 1f);
        path.cubicTo(direction * 22f, 3f, direction * 50f, endY - 5f,
                endX, endY);
        path.cubicTo(direction * 54f, endY + 3f, direction * 23f, 13f,
                width * 0.48f, 5f);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(rootColor, 205));
        canvas.drawPath(path, paint);

        // One restrained highlight follows the root form; it is not a separate color palette.
        path.reset();
        path.moveTo(0f, 1f);
        path.cubicTo(direction * 20f, 5f, direction * 46f, endY - 5f,
                endX * 0.79f, endY - 1f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(1.25f);
        paint.setColor(withAlpha(secondaryTextColor, 76));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    /** Covers the root crown lightly so the roots appear to enter the ground. */
    private void drawRootSoilCap(Canvas canvas) {
        path.reset();
        path.moveTo(-47f, 1f);
        path.cubicTo(-38f, -8f, 30f, -8f, 47f, 1f);
        path.cubicTo(37f, 14f, -35f, 15f, -47f, 1f);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(soilColor, 232));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.1f);
        paint.setColor(withAlpha(soilEdgeColor, 88));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawPlant(Canvas canvas, boolean mature) {
        // Main stalk and branches share one accent-derived tonal range.
        drawStemSegment(canvas, 0f, 7f, 0f, -255f, 16f);
        drawBranch(canvas, 0f, -140f, -35f, -198f, -95f, -205f, -158f, -220f);
        drawBranch(canvas, 0f, -140f, 35f, -198f, 95f, -205f, 158f, -220f);

        drawLeaf(canvas, -75f, -190f, -180f, -222f, 38f);
        drawLeaf(canvas, 75f, -190f, 180f, -222f, 38f);
        drawLeaf(canvas, -48f, -162f, -72f, -102f, 31f);
        drawLeaf(canvas, 48f, -162f, 72f, -102f, 31f);
        drawLeaf(canvas, -34f, -70f, -112f, -83f, 25f);
        drawLeaf(canvas, 34f, -70f, 112f, -83f, 25f);

        drawBud(canvas);

        drawLeafVein(canvas, -75f, -190f, -180f, -222f);
        drawLeafVein(canvas, 75f, -190f, 180f, -222f);
        drawLeafVein(canvas, -48f, -162f, -72f, -102f);
        drawLeafVein(canvas, 48f, -162f, 72f, -102f);
        drawLeafVein(canvas, -34f, -70f, -112f, -83f);
        drawLeafVein(canvas, 34f, -70f, 112f, -83f);

        if (mature) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.1f);
            paint.setColor(withAlpha(leafLightColor, 165));
            path.reset();
            path.moveTo(-5f, -250f);
            path.cubicTo(-8f, -294f, 6f, -342f, 0f, -383f);
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void drawStemSegment(Canvas canvas, float x0, float y0, float x1, float y1, float width) {
        path.reset();
        path.moveTo(x0, y0);
        path.cubicTo(x0 - 5f, (y0 + y1) * 0.30f,
                x1 + 5f, (y0 + y1) * 0.72f, x1, y1);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(width);
        paint.setColor(leafDarkColor);
        canvas.drawPath(path, paint);
        paint.setStrokeWidth(Math.max(2f, width * 0.24f));
        paint.setColor(withAlpha(leafLightColor, 170));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawBranch(Canvas canvas, float x0, float y0, float x1, float y1,
                            float x2, float y2, float x3, float y3) {
        path.reset();
        path.moveTo(x0, y0);
        path.cubicTo(x1, y1, x2, y2, x3, y3);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(10f);
        paint.setColor(leafDarkColor);
        canvas.drawPath(path, paint);
        paint.setStrokeWidth(3f);
        paint.setColor(withAlpha(leafLightColor, 170));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawBud(Canvas canvas) {
        // The tall, pointed central leaf keeps the recognizable JX2 silhouette.
        path.reset();
        path.moveTo(0f, -390f);
        path.cubicTo(-52f, -365f, -91f, -323f, -91f, -274f);
        path.cubicTo(-91f, -226f, -48f, -197f, 0f, -193f);
        path.cubicTo(48f, -197f, 91f, -226f, 91f, -274f);
        path.cubicTo(91f, -323f, 52f, -365f, 0f, -390f);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(leafDarkColor);
        canvas.drawPath(path, paint);

        path.reset();
        path.moveTo(0f, -379f);
        path.cubicTo(-39f, -350f, -70f, -313f, -70f, -274f);
        path.cubicTo(-70f, -236f, -36f, -213f, 0f, -207f);
        path.cubicTo(36f, -213f, 70f, -236f, 70f, -274f);
        path.cubicTo(70f, -313f, 39f, -350f, 0f, -379f);
        path.close();
        paint.setColor(accentColor);
        canvas.drawPath(path, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(4.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(withAlpha(primaryTextColor, 205));
        path.reset();
        path.moveTo(-44f, -345f);
        path.quadTo(-31f, -276f, 0f, -236f);
        path.quadTo(31f, -276f, 44f, -345f);
        canvas.drawPath(path, paint);

        paint.setStrokeWidth(2.4f);
        paint.setColor(withAlpha(leafLightColor, 195));
        path.reset();
        path.moveTo(0f, -383f);
        path.quadTo(7f, -305f, 0f, -222f);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawLeaf(Canvas canvas, float startX, float startY,
                          float endX, float endY, float halfWidth) {
        float dx = endX - startX;
        float dy = endY - startY;
        float length = (float) Math.hypot(dx, dy);
        float px = -dy / length * halfWidth;
        float py = dx / length * halfWidth;
        float midX = (startX + endX) * 0.5f;
        float midY = (startY + endY) * 0.5f;

        path.reset();
        path.moveTo(startX, startY);
        path.quadTo(midX + px, midY + py, endX, endY);
        path.quadTo(midX - px, midY - py, startX, startY);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(accentColor);
        canvas.drawPath(path, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.6f);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(withAlpha(leafDarkColor, 230));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);

        // A slim highlight on one edge gives the leaf volume with a theme-derived tone.
        path.reset();
        path.moveTo(startX + px * 0.55f, startY + py * 0.55f);
        path.quadTo(midX + px * 0.56f, midY + py * 0.56f,
                endX + (startX - endX) * 0.08f, endY + (startY - endY) * 0.08f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.4f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(withAlpha(leafLightColor, 170));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawLeafVein(Canvas canvas, float startX, float startY,
                              float endX, float endY) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(withAlpha(leafDetailColor, 205));
        path.reset();
        path.moveTo(startX, startY);
        path.quadTo((startX + endX) * 0.5f, (startY + endY) * 0.5f - 4f,
                endX, endY);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawMatureSparkles(Canvas canvas, float centerX, float groundY,
                                    float scale, long animationTime) {
        float pulse = 0.5f + 0.5f * (float) Math.sin((animationTime - animationStart) / 520.0);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(accentColor, (int) (45f + 75f * pulse)));
        float radius = dp(1.3f + 1.2f * pulse);
        canvas.drawCircle(centerX - 42f * scale, groundY - 225f * scale, radius, paint);
        canvas.drawCircle(centerX + 54f * scale, groundY - 270f * scale, radius * 0.8f, paint);
        canvas.drawCircle(centerX + 8f * scale, groundY - 350f * scale, radius, paint);
        canvas.drawCircle(centerX - 66f * scale, groundY - 315f * scale, radius * 0.7f, paint);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private static int scaleColor(int color, float factor) {
        return Color.argb(Color.alpha(color),
                Math.min(255, Math.round(Color.red(color) * factor)),
                Math.min(255, Math.round(Color.green(color) * factor)),
                Math.min(255, Math.round(Color.blue(color) * factor)));
    }

    private static int blendColors(int from, int to, float amount) {
        float t = Math.max(0f, Math.min(1f, amount));
        return Color.argb(
                Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t),
                Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t));
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }
}
