package wallet.games;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.os.SystemClock;

/** Canvas-rendered plant. All visible colors are resolved from the active Android theme. */
public final class GardenPlantView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();

    private int backgroundColor;
    private int primaryTextColor;
    private int secondaryTextColor;
    private int accentColor;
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
        primaryTextColor = resolveColor(android.R.attr.textColorPrimary, Color.TRANSPARENT);
        secondaryTextColor = resolveColor(android.R.attr.textColorSecondary, primaryTextColor);
        accentColor = resolveColor(android.R.attr.colorAccent, secondaryTextColor);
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
        return value.data;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) return;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(backgroundColor);
        canvas.drawRect(0f, 0f, width, height, paint);

        float centerX = width * 0.5f;
        float groundY = height * 0.78f;
        drawGround(canvas, centerX, groundY, width);

        if (!planted) {
            drawSeed(canvas, centerX, groundY);
            return;
        }

        float growthFraction = progress / 100f;
        float scale = 0.18f + 0.82f * (float) Math.sqrt(growthFraction);
        float availableWidthScale = Math.min(1f, (width * 0.43f) / 190f);
        float availableHeightScale = Math.min(1f, (height * 0.68f) / 390f);
        scale *= Math.min(availableWidthScale, availableHeightScale);

        long animationTime = SystemClock.uptimeMillis();
        float sway = (float) Math.sin((animationTime - animationStart) / 850.0) * 1.8f;
        canvas.save();
        canvas.translate(centerX, groundY + 4f);
        canvas.scale(scale, scale);
        canvas.rotate(sway, 0f, -180f);
        if (stage == 1) {
            drawSeedling(canvas);
        } else {
            drawRoots(canvas);
            drawPlant(canvas, stage >= 5);
        }
        canvas.restore();

        if (stage >= 5) drawMatureSparkles(canvas, centerX, groundY, scale, animationTime);
        postInvalidateOnAnimation();
    }

    private void drawGround(Canvas canvas, float centerX, float groundY, float width) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(secondaryTextColor, 28));
        oval.set(centerX - width * 0.38f, groundY - 8f,
                centerX + width * 0.38f, groundY + 25f);
        canvas.drawOval(oval, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.4f);
        paint.setColor(withAlpha(secondaryTextColor, 55));
        for (int i = -2; i <= 2; i++) {
            float x = centerX + i * width * 0.105f;
            canvas.drawLine(x, groundY + 24f, x + i * 6f, groundY + 34f, paint);
        }
        drawGrass(canvas, centerX - width * 0.31f, heightForGround(groundY, -62f), 22f);
        drawGrass(canvas, centerX + width * 0.30f, heightForGround(groundY, -74f), 25f);
        drawGrass(canvas, centerX - width * 0.34f, heightForGround(groundY, 30f), 18f);
        drawGrass(canvas, centerX + width * 0.35f, heightForGround(groundY, 23f), 20f);
        drawRock(canvas, centerX - width * 0.29f, groundY + 7f, 10f);
        drawRock(canvas, centerX + width * 0.27f, groundY - 30f, 8f);
        paint.setStyle(Paint.Style.FILL);
    }

    private float heightForGround(float groundY, float offset) {
        return groundY + offset;
    }

    private void drawGrass(Canvas canvas, float x, float y, float size) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(2f);
        paint.setColor(withAlpha(secondaryTextColor, 95));
        canvas.drawLine(x, y, x - size * 0.32f, y - size, paint);
        canvas.drawLine(x, y, x + size * 0.04f, y - size * 1.35f, paint);
        canvas.drawLine(x, y, x + size * 0.42f, y - size * 0.9f, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawRock(Canvas canvas, float x, float y, float size) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(secondaryTextColor, 48));
        oval.set(x - size, y - size * 0.55f, x + size, y + size * 0.55f);
        canvas.drawOval(oval, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f);
        paint.setColor(withAlpha(primaryTextColor, 55));
        canvas.drawOval(oval, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawSeed(Canvas canvas, float centerX, float groundY) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(accentColor);
        oval.set(centerX - 8f, groundY - 12f, centerX + 8f, groundY + 7f);
        canvas.drawOval(oval, paint);
        paint.setColor(withAlpha(primaryTextColor, 100));
        canvas.drawCircle(centerX - 2f, groundY - 6f, 2.2f, paint);
    }

    private void drawSeedling(Canvas canvas) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(8f);
        paint.setColor(secondaryTextColor);
        path.reset();
        path.moveTo(0f, 4f);
        path.cubicTo(-2f, -28f, 4f, -58f, 0f, -112f);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
        drawLeaf(canvas, -1f, -66f, -54f, -91f, 18f);
        drawLeaf(canvas, 1f, -78f, 52f, -105f, 18f);
        drawLeafVein(canvas, -1f, -66f, -54f, -91f);
        drawLeafVein(canvas, 1f, -78f, 52f, -105f);
        paint.setColor(accentColor);
        canvas.drawCircle(0f, -113f, 5f, paint);
    }

    private void drawRoots(Canvas canvas) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(8f);
        paint.setColor(secondaryTextColor);
        drawRoot(canvas, 0f, 0f, -52f, 18f, -98f, 46f, -165f, 36f);
        drawRoot(canvas, 0f, 0f, -34f, 27f, -65f, 62f, -105f, 76f);
        drawRoot(canvas, 0f, 0f, 18f, 25f, 62f, 55f, 125f, 63f);
        drawRoot(canvas, 0f, 0f, 46f, 22f, 95f, 52f, 168f, 38f);
        drawRoot(canvas, 0f, 0f, -8f, 30f, -18f, 65f, -30f, 88f);
        drawRoot(canvas, 0f, 0f, 10f, 34f, 27f, 64f, 52f, 91f);
        drawRoot(canvas, -8f, 9f, -82f, 11f, -123f, 18f, -184f, 16f);
        drawRoot(canvas, 7f, 10f, 74f, 12f, 130f, 18f, 190f, 10f);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawRoot(Canvas canvas, float x0, float y0, float x1, float y1,
                          float x2, float y2, float x3, float y3) {
        path.reset();
        path.moveTo(x0, y0);
        path.cubicTo(x1, y1, x2, y2, x3, y3);
        canvas.drawPath(path, paint);
    }

    private void drawPlant(Canvas canvas, boolean mature) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(16f);
        paint.setColor(secondaryTextColor);
        path.reset();
        path.moveTo(0f, 6f);
        path.cubicTo(-6f, -76f, 7f, -154f, 0f, -255f);
        canvas.drawPath(path, paint);

        paint.setStrokeWidth(10f);
        path.reset();
        path.moveTo(0f, -140f);
        path.cubicTo(-35f, -198f, -95f, -204f, -158f, -220f);
        canvas.drawPath(path, paint);
        path.reset();
        path.moveTo(0f, -140f);
        path.cubicTo(35f, -198f, 95f, -204f, 158f, -220f);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);

        drawLeaf(canvas, -75f, -190f, -180f, -222f, 37f);
        drawLeaf(canvas, 75f, -190f, 180f, -222f, 37f);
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
            paint.setStrokeWidth(2.6f);
            paint.setColor(withAlpha(primaryTextColor, 150));
            canvas.drawLine(-7f, -252f, -7f, -390f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void drawBud(Canvas canvas) {
        path.reset();
        path.moveTo(0f, -390f);
        path.cubicTo(-52f, -365f, -91f, -323f, -91f, -274f);
        path.cubicTo(-91f, -226f, -48f, -197f, 0f, -193f);
        path.cubicTo(48f, -197f, 91f, -226f, 91f, -274f);
        path.cubicTo(91f, -323f, 52f, -365f, 0f, -390f);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(accentColor);
        canvas.drawPath(path, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(5f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(withAlpha(primaryTextColor, 210));
        path.reset();
        path.moveTo(-44f, -345f);
        path.quadTo(-32f, -275f, 0f, -236f);
        path.quadTo(32f, -275f, 44f, -345f);
        canvas.drawPath(path, paint);

        paint.setStrokeWidth(3f);
        paint.setColor(withAlpha(primaryTextColor, 155));
        path.reset();
        path.moveTo(0f, -383f);
        path.quadTo(8f, -300f, 0f, -222f);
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
        paint.setStrokeWidth(2f);
        paint.setColor(withAlpha(primaryTextColor, 170));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawLeafVein(Canvas canvas, float startX, float startY,
                              float endX, float endY) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(withAlpha(primaryTextColor, 190));
        path.reset();
        path.moveTo(startX, startY);
        path.quadTo((startX + endX) * 0.5f, (startY + endY) * 0.5f - 4f,
                endX, endY);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawMatureSparkles(Canvas canvas, float centerX, float groundY,
                                    float scale, long animationTime) {
        float pulse = 0.55f + 0.45f * (float) Math.sin((animationTime - animationStart) / 430.0);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(accentColor, (int) (80f + 110f * pulse)));
        float radius = 2f + 2f * pulse;
        canvas.drawCircle(centerX - 42f * scale, groundY - 225f * scale, radius, paint);
        canvas.drawCircle(centerX + 54f * scale, groundY - 270f * scale, radius * 0.8f, paint);
        canvas.drawCircle(centerX + 8f * scale, groundY - 350f * scale, radius, paint);
        canvas.drawCircle(centerX - 66f * scale, groundY - 315f * scale, radius * 0.7f, paint);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, alpha)) << 24);
    }
}
