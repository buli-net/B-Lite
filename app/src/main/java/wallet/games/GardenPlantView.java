package wallet.games;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/**
 * Canvas-rendered Bát Nhã tree and garden scene. The palette is generated from
 * the active app theme color: hue shifts plus saturation/value adjustments make
 * the foliage, soil and highlights without introducing fixed game color values.
 */
public final class GardenPlantView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path secondaryPath = new Path();
    private final RectF oval = new RectF();
    private final float[] hsv = new float[3];

    private int themeSeed;
    private int themeBackground;
    private int themeText;
    private int fieldTop;
    private int fieldBase;
    private int fieldPatch;
    private int fieldShadow;
    private int grassDark;
    private int grassMid;
    private int grassLight;
    private int leafOutline;
    private int leafDark;
    private int leafMid;
    private int leafLight;
    private int leafHighlight;
    private int leafVein;
    private int goldDark;
    private int gold;
    private int goldLight;
    private int soilDark;
    private int soilMid;
    private int soilLight;
    private int rootDark;
    private int rootMid;
    private int stoneColor;
    private int flowerColor;
    private int shadowColor;
    private boolean darkTheme;

    private boolean planted;
    private int stage;
    private int progress;
    private long animationStart;
    private boolean touchStartedOnTree;
    private float lastTapX;
    private float lastTapY;
    private long tapAnimationStart;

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
        setClickable(false);
        setLongClickable(true);
        setFocusable(false);
        setForeground(null);
        animationStart = SystemClock.uptimeMillis();
        resolveThemePalette();
    }

    public void setPlantState(boolean hasPlant, int growthStage, int growthPercent) {
        int safeStage = Math.max(0, Math.min(5, growthStage));
        int safeProgress = Math.max(0, Math.min(100, growthPercent));
        if (planted == hasPlant && stage == safeStage && progress == safeProgress) return;
        planted = hasPlant;
        stage = safeStage;
        progress = safeProgress;
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touchStartedOnTree = isInteractivePoint(event.getX(), event.getY());
            if (!touchStartedOnTree) return false;
            lastTapX = event.getX();
            lastTapY = event.getY();
        } else if (!touchStartedOnTree) {
            return false;
        } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            lastTapX = event.getX();
            lastTapY = event.getY();
            if (!isInteractivePoint(event.getX(), event.getY())) cancelLongPress();
        } else if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            lastTapX = event.getX();
            lastTapY = event.getY();
        }

        boolean handled = super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_UP
                || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            touchStartedOnTree = false;
        }
        return handled;
    }

    /** Called for a short tap only; long-press is consumed by the action dialogue. */
    public void playTapEffect() {
        tapAnimationStart = SystemClock.uptimeMillis();
        invalidate();
        postInvalidateOnAnimation();
    }

    /** Long-press hit target follows the visible tree; an empty plot remains plantable. */
    private boolean isInteractivePoint(float x, float y) {
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) return false;
        float cx = width * 0.5f;
        float groundY = height * 0.81f;
        if (!planted) {
            float radiusX = Math.min(width * 0.39f, dp(170f));
            return Math.abs(x - cx) <= radiusX
                    && y >= groundY - dp(48f) && y <= groundY + dp(48f);
        }
        float growthScale = 0.31f + 0.69f * (float) Math.sqrt(progress / 100f);
        float scale = Math.min((width * 0.92f) / 390f,
                (height * 0.80f) / 545f) * growthScale;
        return x >= cx - 205f * scale && x <= cx + 205f * scale
                && y >= groundY - 548f * scale && y <= groundY + 55f * scale;
    }

    @Override
    protected void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        resolveThemePalette();
        invalidate();
    }

    private void resolveThemePalette() {
        int[] attrs = {
                androidx.appcompat.R.attr.colorControlActivated,
                androidx.appcompat.R.attr.colorAccent,
                android.R.attr.colorBackground,
                android.R.attr.textColorPrimary,
                android.R.attr.textColorSecondary
        };
        TypedArray a = getContext().obtainStyledAttributes(attrs);
        themeSeed = a.getColor(0, a.getColor(1, 0xff009688));
        themeBackground = a.getColor(2, Color.WHITE);
        themeText = a.getColor(3, Color.BLACK);
        int secondary = a.getColor(4, themeText);
        a.recycle();

        darkTheme = Color.luminance(themeBackground) < 0.42f;
        Color.colorToHSV(themeSeed, hsv);
        float sourceHue = hsv[0];
        float sourceSat = Math.max(0.42f, hsv[1]);

        // Generate a related botanical range from the system theme accent.
        // For the app's teal accent this rotates toward leaf green and warm gold.
        float greenHue = wrapHue(sourceHue - 32f);
        float grassHue = wrapHue(greenHue + 13f);
        float yellowHue = wrapHue(sourceHue - 116f);
        float earthHue = wrapHue(sourceHue - 132f);
        float darkFactor = darkTheme ? 0.72f : 1f;

        leafOutline = tone(greenHue, Math.max(0.72f, sourceSat), 0.20f * darkFactor);
        leafDark = tone(greenHue, Math.max(0.78f, sourceSat), 0.31f * darkFactor);
        leafMid = tone(greenHue + 3f, Math.max(0.72f, sourceSat), (darkTheme ? 0.49f : 0.58f));
        leafLight = tone(greenHue + 7f, Math.max(0.62f, sourceSat * 0.95f), (darkTheme ? 0.66f : 0.77f));
        leafHighlight = tone(greenHue + 12f, Math.max(0.48f, sourceSat * 0.78f), (darkTheme ? 0.82f : 0.96f));
        leafVein = tone(greenHue - 4f, Math.max(0.66f, sourceSat), (darkTheme ? 0.34f : 0.43f));

        goldDark = tone(yellowHue, Math.max(0.62f, sourceSat), darkTheme ? 0.58f : 0.72f);
        gold = tone(yellowHue + 4f, Math.max(0.72f, sourceSat), darkTheme ? 0.80f : 0.96f);
        goldLight = tone(yellowHue + 7f, Math.max(0.42f, sourceSat * 0.72f), darkTheme ? 0.90f : 1f);

        fieldTop = tone(grassHue + 4f, Math.max(0.34f, sourceSat * 0.66f), darkTheme ? 0.24f : 0.72f);
        fieldBase = tone(grassHue, Math.max(0.42f, sourceSat * 0.82f), darkTheme ? 0.30f : 0.82f);
        fieldPatch = tone(grassHue + 8f, Math.max(0.40f, sourceSat * 0.88f), darkTheme ? 0.35f : 0.89f);
        fieldShadow = tone(grassHue - 8f, Math.max(0.50f, sourceSat), darkTheme ? 0.19f : 0.45f);
        grassDark = tone(greenHue - 7f, Math.max(0.65f, sourceSat), darkTheme ? 0.24f : 0.32f);
        grassMid = tone(greenHue + 2f, Math.max(0.62f, sourceSat), darkTheme ? 0.39f : 0.51f);
        grassLight = tone(greenHue + 8f, Math.max(0.48f, sourceSat * 0.82f), darkTheme ? 0.58f : 0.73f);

        soilDark = tone(earthHue, 0.62f, darkTheme ? 0.19f : 0.31f);
        soilMid = tone(earthHue + 4f, 0.55f, darkTheme ? 0.30f : 0.47f);
        soilLight = tone(earthHue + 9f, 0.42f, darkTheme ? 0.39f : 0.63f);
        rootDark = tone(earthHue - 5f, 0.65f, darkTheme ? 0.16f : 0.24f);
        rootMid = tone(earthHue + 3f, 0.54f, darkTheme ? 0.32f : 0.44f);

        stoneColor = blend(secondary, soilLight, 0.62f);
        flowerColor = blend(themeText, goldLight, 0.62f);
        shadowColor = blend(fieldShadow, soilDark, 0.55f);
        paint.setStyle(Paint.Style.FILL);
    }

    private int tone(float hue, float saturation, float value) {
        return Color.HSVToColor(new float[]{wrapHue(hue), clamp01(saturation), clamp01(value)});
    }

    private static float wrapHue(float value) {
        float result = value % 360f;
        return result < 0f ? result + 360f : result;
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static int blend(int from, int to, float amount) {
        float t = clamp01(amount);
        return Color.argb(
                Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t),
                Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t));
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00ffffff) | ((Math.max(0, Math.min(255, alpha)) & 0xff) << 24);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        long now = SystemClock.uptimeMillis();
        drawField(canvas, w, h, now);

        float centerX = w * 0.5f;
        float groundY = h * 0.81f;
        float bedWidth = Math.min(w * 0.78f, dp(330f));
        drawSoilBed(canvas, centerX, groundY, bedWidth, now);

        if (!planted) {
            drawSeedOnSoil(canvas, centerX, groundY);
            return;
        }

        float growth = progress / 100f;
        float growthScale = 0.31f + 0.69f * (float) Math.sqrt(growth);
        float fitWidth = (w * 0.92f) / 390f;
        float fitHeight = (h * 0.80f) / 545f;
        float scale = Math.min(fitWidth, fitHeight) * growthScale;

        canvas.save();
        canvas.translate(centerX, groundY - dp(2f));
        canvas.scale(scale, scale);

        if (stage >= 2) drawRoots(canvas);
        else drawTinyRoots(canvas);

        float breeze = (float) Math.sin((now - animationStart) / 1700.0) * 1.25f;
        float tapImpulse = 0f;
        if (tapAnimationStart > 0L) {
            float elapsed = (now - tapAnimationStart) / 520f;
            if (elapsed < 1f) {
                // A quick touch bends the stem away, then lets it spring back.
                tapImpulse = (float) (Math.sin(elapsed * Math.PI * 3.0)
                        * (1f - elapsed) * 8.5f);
                postInvalidateOnAnimation();
            } else {
                tapAnimationStart = 0L;
            }
        }
        canvas.save();
        canvas.rotate(breeze + tapImpulse, 0f, -275f);
        if (stage <= 1) drawSeedling(canvas);
        else drawMatureForm(canvas, stage >= 5, now);
        canvas.restore();

        drawRootCrown(canvas);
        canvas.restore();

        if (tapAnimationStart > 0L) {
            float elapsed = (now - tapAnimationStart) / 520f;
            if (elapsed < 1f) drawTapRipple(canvas, lastTapX, lastTapY, elapsed);
        }
        if (stage >= 5) drawMatureAtmosphere(canvas, centerX, groundY, scale, now);
        drawFloatingLeaves(canvas, centerX, groundY, scale, now);
        postInvalidateOnAnimation();
    }

    private void drawTapRipple(Canvas canvas, float x, float y, float elapsed) {
        float radius = dp(5f + elapsed * 25f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.6f));
        paint.setColor(withAlpha(goldLight, (int) (150f * (1f - elapsed))));
        canvas.drawCircle(x, y, radius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawField(Canvas canvas, float width, float height, long now) {
        paint.setShader(new LinearGradient(0f, 0f, 0f, height,
                fieldTop, fieldBase, Shader.TileMode.CLAMP));
        canvas.drawRect(0f, 0f, width, height, paint);
        paint.setShader(null);

        // Irregular grass patches keep the garden from looking like a flat UI panel.
        drawFieldPatch(canvas, width * 0.12f, height * 0.20f, width * 0.18f, height * 0.05f, 0.16f);
        drawFieldPatch(canvas, width * 0.80f, height * 0.16f, width * 0.16f, height * 0.045f, 0.12f);
        drawFieldPatch(canvas, width * 0.20f, height * 0.61f, width * 0.20f, height * 0.05f, 0.10f);
        drawFieldPatch(canvas, width * 0.84f, height * 0.57f, width * 0.19f, height * 0.06f, 0.12f);

        float[][] tufts = {
                {0.07f, 0.16f, 0.72f}, {0.24f, 0.10f, 0.82f}, {0.69f, 0.10f, 0.78f},
                {0.91f, 0.24f, 0.76f}, {0.08f, 0.47f, 0.84f}, {0.88f, 0.47f, 0.72f},
                {0.17f, 0.69f, 0.65f}, {0.80f, 0.70f, 0.76f}, {0.06f, 0.86f, 0.68f},
                {0.93f, 0.85f, 0.78f}
        };
        for (int i = 0; i < tufts.length; i++) {
            drawGrassCluster(canvas, width * tufts[i][0], height * tufts[i][1],
                    dp(15f + 12f * tufts[i][2]), (i % 2 == 0) ? grassDark : grassMid);
        }

        // Small ground flecks are placed deterministically so the field does not flicker.
        for (int i = 0; i < 54; i++) {
            float x = (float) ((i * 97L + 31L) % 997L) / 997f * width;
            float y = (float) ((i * 173L + 53L) % 991L) / 991f * height;
            float r = dp(0.7f + (i % 3) * 0.45f);
            paint.setColor(withAlpha((i % 4 == 0) ? grassLight : grassDark,
                    24 + (i % 3) * 10));
            canvas.drawCircle(x, y, r, paint);
        }

        drawRock(canvas, width * 0.14f, height * 0.22f, dp(22f));
        drawRock(canvas, width * 0.88f, height * 0.60f, dp(14f));
        drawRock(canvas, width * 0.19f, height * 0.84f, dp(18f));
        drawFlower(canvas, width * 0.06f, height * 0.29f, dp(5f));
        drawFlower(canvas, width * 0.92f, height * 0.34f, dp(4.5f));
        drawFlower(canvas, width * 0.86f, height * 0.91f, dp(4f));
    }

    private void drawFieldPatch(Canvas canvas, float x, float y, float rx, float ry, float alpha) {
        paint.setColor(withAlpha(fieldPatch, (int) (255f * alpha)));
        oval.set(x - rx, y - ry, x + rx, y + ry);
        canvas.drawOval(oval, paint);
        paint.setColor(withAlpha(fieldShadow, (int) (255f * alpha * 0.55f)));
        oval.inset(rx * 0.22f, ry * 0.25f);
        canvas.drawOval(oval, paint);
    }

    private void drawGrassCluster(Canvas canvas, float x, float y, float size, int color) {
        paint.setStyle(Paint.Style.FILL);
        for (int blade = 0; blade < 7; blade++) {
            float offset = (blade - 3f) * size * 0.11f;
            float lean = (blade - 3f) * size * 0.16f;
            path.reset();
            path.moveTo(x + offset - size * 0.045f, y);
            path.quadTo(x + offset + lean * 0.34f, y - size * 0.42f,
                    x + offset + lean, y - size * (0.62f + (blade % 3) * 0.10f));
            path.quadTo(x + offset + lean * 0.34f, y - size * 0.43f,
                    x + offset + size * 0.045f, y);
            path.close();
            paint.setColor(withAlpha((blade % 3 == 0) ? grassLight : color, 145 + (blade % 3) * 26));
            canvas.drawPath(path, paint);
        }
    }

    private void drawRock(Canvas canvas, float x, float y, float size) {
        path.reset();
        path.moveTo(x - size, y + size * 0.20f);
        path.lineTo(x - size * 0.68f, y - size * 0.50f);
        path.lineTo(x - size * 0.10f, y - size * 0.84f);
        path.lineTo(x + size * 0.58f, y - size * 0.52f);
        path.lineTo(x + size, y + size * 0.28f);
        path.quadTo(x, y + size * 0.76f, x - size, y + size * 0.20f);
        path.close();
        paint.setColor(withAlpha(soilDark, 95));
        canvas.drawPath(path, paint);
        canvas.save();
        canvas.translate(-size * 0.08f, -size * 0.10f);
        paint.setColor(withAlpha(stoneColor, 200));
        canvas.drawPath(path, paint);
        paint.setColor(withAlpha(themeText, darkTheme ? 72 : 30));
        path.reset();
        path.moveTo(x - size * 0.62f, y - size * 0.05f);
        path.lineTo(x - size * 0.45f, y - size * 0.48f);
        path.lineTo(x - size * 0.08f, y - size * 0.69f);
        path.lineTo(x + size * 0.15f, y - size * 0.37f);
        path.close();
        canvas.drawPath(path, paint);
        canvas.restore();
    }

    private void drawFlower(Canvas canvas, float x, float y, float size) {
        paint.setColor(withAlpha(flowerColor, 220));
        for (int i = 0; i < 5; i++) {
            double angle = Math.PI * 2.0 * i / 5.0;
            canvas.drawCircle(x + (float) Math.cos(angle) * size * 0.72f,
                    y + (float) Math.sin(angle) * size * 0.72f, size * 0.43f, paint);
        }
        paint.setColor(gold);
        canvas.drawCircle(x, y, size * 0.30f, paint);
    }

    private void drawSoilBed(Canvas canvas, float cx, float y, float width, long now) {
        float rx = width * 0.50f;
        float ry = Math.max(dp(26f), width * 0.115f);

        oval.set(cx - rx * 0.98f, y - ry * 0.25f,
                cx + rx * 0.98f, y + ry * 0.88f);
        paint.setColor(withAlpha(shadowColor, darkTheme ? 145 : 95));
        canvas.drawOval(oval, paint);

        oval.set(cx - rx, y - ry * 0.56f, cx + rx, y + ry * 0.63f);
        paint.setShader(new LinearGradient(0f, y - ry, 0f, y + ry,
                soilLight, soilMid, Shader.TileMode.CLAMP));
        canvas.drawOval(oval, paint);
        paint.setShader(null);

        // A soft grassy lip ties the mound to the surrounding field.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(4f));
        paint.setColor(withAlpha(grassMid, 155));
        oval.inset(dp(2f), ry * 0.20f);
        canvas.drawArc(oval, 185f, 170f, false, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(withAlpha(soilDark, 125));
        canvas.drawOval(oval, paint);
        paint.setStyle(Paint.Style.FILL);

        // Small clods and stones make roots visually enter a shared soil surface.
        drawSoilClod(canvas, cx - rx * 0.55f, y + ry * 0.12f, dp(9f));
        drawSoilClod(canvas, cx + rx * 0.48f, y + ry * 0.16f, dp(7f));
        drawSoilClod(canvas, cx - rx * 0.12f, y + ry * 0.38f, dp(5f));
        drawGrassCluster(canvas, cx - rx * 0.86f, y - ry * 0.05f, dp(12f), grassDark);
        drawGrassCluster(canvas, cx + rx * 0.84f, y - ry * 0.02f, dp(11f), grassDark);
    }

    private void drawSoilClod(Canvas canvas, float x, float y, float radius) {
        paint.setColor(withAlpha(soilDark, 145));
        canvas.drawOval(x - radius, y - radius * 0.35f,
                x + radius, y + radius * 0.45f, paint);
        paint.setColor(withAlpha(soilLight, 145));
        canvas.drawOval(x - radius * 0.62f, y - radius * 0.30f,
                x + radius * 0.24f, y + radius * 0.08f, paint);
    }

    private void drawSeedOnSoil(Canvas canvas, float x, float y) {
        paint.setColor(withAlpha(shadowColor, 120));
        oval.set(x - dp(12f), y - dp(1f), x + dp(12f), y + dp(7f));
        canvas.drawOval(oval, paint);
        paint.setColor(goldDark);
        oval.set(x - dp(5f), y - dp(8f), x + dp(5f), y + dp(5f));
        canvas.drawOval(oval, paint);
        paint.setColor(goldLight);
        canvas.drawOval(x - dp(2f), y - dp(6f), x + dp(1f), y + dp(1f), paint);
    }

    private void drawTinyRoots(Canvas canvas) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(4f);
        paint.setColor(rootMid);
        path.reset();
        path.moveTo(0f, 0f);
        path.quadTo(-9f, 12f, -27f, 11f);
        canvas.drawPath(path, paint);
        path.reset();
        path.moveTo(0f, 0f);
        path.quadTo(8f, 11f, 25f, 12f);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawRoots(Canvas canvas) {
        drawRoot(canvas, -142f, 34f, 15f, -1f);
        drawRoot(canvas, -100f, 46f, 11f, -1f);
        drawRoot(canvas, -53f, 31f, 9f, -1f);
        drawRoot(canvas, 142f, 34f, 15f, 1f);
        drawRoot(canvas, 100f, 46f, 11f, 1f);
        drawRoot(canvas, 53f, 31f, 9f, 1f);

        // Short descending taproot stays tucked into the soil instead of hanging like a leg.
        path.reset();
        path.moveTo(-8f, -3f);
        path.cubicTo(-7f, 14f, -5f, 26f, 0f, 34f);
        path.cubicTo(7f, 25f, 8f, 12f, 8f, -3f);
        path.close();
        paint.setColor(rootDark);
        canvas.drawPath(path, paint);
        paint.setColor(withAlpha(rootMid, 190));
        paint.setStrokeWidth(2.5f);
        paint.setStyle(Paint.Style.STROKE);
        path.reset();
        path.moveTo(0f, 1f);
        path.quadTo(0f, 20f, 1f, 27f);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawRoot(Canvas canvas, float endX, float endY, float thickness, float side) {
        path.reset();
        path.moveTo(0f, -7f);
        path.cubicTo(side * 18f, 4f, side * 43f, endY + 9f, endX, endY);
        path.cubicTo(side * 104f, endY + 6f, side * 49f, 22f, side * 10f, 2f);
        path.close();
        paint.setColor(rootDark);
        canvas.drawPath(path, paint);

        path.reset();
        path.moveTo(side * 8f, 1f);
        path.cubicTo(side * 31f, 10f, side * 66f, endY + 1f, endX * 0.86f, endY - 4f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(Math.max(1.6f, thickness * 0.28f));
        paint.setColor(withAlpha(rootMid, 220));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawRootCrown(Canvas canvas) {
        path.reset();
        path.moveTo(-50f, 4f);
        path.cubicTo(-39f, -12f, 30f, -14f, 51f, 1f);
        path.cubicTo(37f, 20f, -35f, 21f, -50f, 4f);
        path.close();
        paint.setColor(soilMid);
        canvas.drawPath(path, paint);
        paint.setColor(withAlpha(soilLight, 175));
        paint.setStrokeWidth(3f);
        paint.setStyle(Paint.Style.STROKE);
        path.reset();
        path.moveTo(-35f, 1f);
        path.quadTo(0f, -8f, 33f, 2f);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawSeedling(Canvas canvas) {
        drawStem(canvas, 0f, 5f, 0f, -160f, 8f);
        drawLeaf(canvas, -1f, -80f, -66f, -119f, 22f, false);
        drawLeaf(canvas, 1f, -103f, 65f, -143f, 21f, false);
        drawLeaf(canvas, 0f, -150f, 0f, -206f, 17f, false);
    }

    private void drawMatureForm(Canvas canvas, boolean mature, long now) {
        // Main trunk and two wide branches form the characteristic JX2 silhouette.
        drawStem(canvas, 0f, 8f, 0f, -372f, 19f);
        drawBranch(canvas, 0f, -248f, -43f, -300f, -108f, -304f, -190f, -307f);
        drawBranch(canvas, 0f, -248f, 43f, -300f, 108f, -304f, 190f, -307f);

        // Broad upper leaves, hanging inner leaves and a low crown of foliage.
        drawLeaf(canvas, -70f, -278f, -194f, -307f, 45f, true);
        drawLeaf(canvas, 70f, -278f, 194f, -307f, 45f, true);
        drawLeaf(canvas, -67f, -268f, -91f, -172f, 35f, true);
        drawLeaf(canvas, 67f, -268f, 91f, -172f, 35f, true);
        drawLeaf(canvas, -31f, -112f, -125f, -128f, 29f, true);
        drawLeaf(canvas, 31f, -112f, 125f, -128f, 29f, true);
        drawLeaf(canvas, -18f, -80f, -60f, -45f, 20f, false);
        drawLeaf(canvas, 18f, -80f, 60f, -45f, 20f, false);

        drawBud(canvas);

        if (mature) {
            float pulse = 0.5f + 0.5f * (float) Math.sin((now - animationStart) / 680.0);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.2f + pulse * 1.3f);
            paint.setColor(withAlpha(gold, 70 + (int) (50f * pulse)));
            oval.set(-123f, -370f, 123f, -250f);
            canvas.drawArc(oval, 205f, 130f, false, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void drawStem(Canvas canvas, float x0, float y0, float x1, float y1, float width) {
        path.reset();
        path.moveTo(x0, y0);
        path.cubicTo(x0 - 5f, y0 - 115f, x1 + 5f, y1 + 105f, x1, y1);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(width);
        paint.setColor(leafOutline);
        canvas.drawPath(path, paint);
        paint.setStrokeWidth(width * 0.66f);
        paint.setColor(leafMid);
        canvas.drawPath(path, paint);
        paint.setStrokeWidth(Math.max(2f, width * 0.15f));
        paint.setColor(withAlpha(leafHighlight, 200));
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
        paint.setStrokeWidth(15f);
        paint.setColor(leafOutline);
        canvas.drawPath(path, paint);
        paint.setStrokeWidth(9f);
        paint.setColor(leafMid);
        canvas.drawPath(path, paint);
        paint.setStrokeWidth(2.5f);
        paint.setColor(withAlpha(leafHighlight, 205));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawBud(Canvas canvas) {
        path.reset();
        path.moveTo(0f, -532f);
        path.cubicTo(-56f, -504f, -94f, -454f, -94f, -407f);
        path.cubicTo(-94f, -355f, -46f, -330f, 0f, -325f);
        path.cubicTo(46f, -330f, 94f, -355f, 94f, -407f);
        path.cubicTo(94f, -454f, 56f, -504f, 0f, -532f);
        path.close();
        paint.setColor(leafOutline);
        canvas.drawPath(path, paint);

        path.reset();
        path.moveTo(-2f, -520f);
        path.cubicTo(-49f, -492f, -78f, -449f, -78f, -407f);
        path.cubicTo(-78f, -365f, -40f, -341f, 0f, -337f);
        path.cubicTo(40f, -341f, 78f, -365f, 78f, -407f);
        path.cubicTo(78f, -449f, 46f, -492f, -2f, -520f);
        path.close();
        paint.setShader(new LinearGradient(0f, -525f, 0f, -330f,
                leafHighlight, leafMid, Shader.TileMode.CLAMP));
        canvas.drawPath(path, paint);
        paint.setShader(null);

        // Inner central blade and alternating vein marks give the bud layered foliage.
        path.reset();
        path.moveTo(0f, -520f);
        path.cubicTo(-30f, -479f, -51f, -431f, -38f, -384f);
        path.cubicTo(-29f, -356f, -11f, -343f, 0f, -338f);
        path.cubicTo(12f, -347f, 31f, -369f, 40f, -396f);
        path.cubicTo(51f, -438f, 30f, -482f, 0f, -520f);
        path.close();
        paint.setColor(withAlpha(leafDark, 230));
        canvas.drawPath(path, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(4f);
        paint.setColor(withAlpha(leafLight, 220));
        path.reset();
        path.moveTo(0f, -520f);
        path.quadTo(-7f, -431f, 0f, -344f);
        canvas.drawPath(path, paint);

        // Yellow V is a hue-shifted version of the theme accent, not a fixed swatch.
        paint.setStrokeWidth(20f);
        paint.setColor(goldDark);
        path.reset();
        path.moveTo(-54f, -491f);
        path.cubicTo(-48f, -426f, -31f, -373f, 0f, -356f);
        path.cubicTo(31f, -373f, 48f, -426f, 54f, -491f);
        canvas.drawPath(path, paint);
        paint.setStrokeWidth(13f);
        paint.setColor(gold);
        canvas.drawPath(path, paint);
        paint.setStrokeWidth(3.5f);
        paint.setColor(goldLight);
        path.reset();
        path.moveTo(-49f, -486f);
        path.cubicTo(-42f, -425f, -25f, -380f, 0f, -365f);
        path.cubicTo(25f, -380f, 42f, -425f, 49f, -486f);
        canvas.drawPath(path, paint);

        // Fine diagonal leaf veins along the two outer lobes.
        paint.setStrokeWidth(2.2f);
        paint.setColor(withAlpha(leafHighlight, 210));
        for (int i = 0; i < 5; i++) {
            float y = -490f + i * 24f;
            float x = 26f + i * 8f;
            path.reset();
            path.moveTo(0f, y + 17f);
            path.quadTo(x * 0.55f, y + 6f, x, y - 4f);
            canvas.drawPath(path, paint);
            path.reset();
            path.moveTo(0f, y + 17f);
            path.quadTo(-x * 0.55f, y + 6f, -x, y - 4f);
            canvas.drawPath(path, paint);
        }
        paint.setStyle(Paint.Style.FILL);

        // Small sepals at the base of the bud.
        drawLeaf(canvas, -20f, -348f, -60f, -375f, 18f, false);
        drawLeaf(canvas, 20f, -348f, 60f, -375f, 18f, false);
    }

    private void drawLeaf(Canvas canvas, float startX, float startY,
                          float endX, float endY, float halfWidth, boolean veins) {
        float dx = endX - startX;
        float dy = endY - startY;
        float length = Math.max(1f, (float) Math.hypot(dx, dy));
        float px = -dy / length * halfWidth;
        float py = dx / length * halfWidth;
        float midX = (startX + endX) * 0.5f;
        float midY = (startY + endY) * 0.5f;

        path.reset();
        path.moveTo(startX, startY);
        path.quadTo(midX + px, midY + py, endX, endY);
        path.quadTo(midX - px, midY - py, startX, startY);
        path.close();

        paint.setColor(leafOutline);
        canvas.drawPath(path, paint);
        secondaryPath.set(path);
        secondaryPath.offset(-px * 0.12f, -py * 0.12f);
        paint.setShader(new LinearGradient(startX, startY, endX, endY,
                leafHighlight, leafMid, Shader.TileMode.CLAMP));
        canvas.drawPath(secondaryPath, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(2.3f);
        paint.setColor(withAlpha(leafLight, 220));
        path.reset();
        path.moveTo(startX, startY);
        path.quadTo(midX + px * 0.10f, midY + py * 0.10f,
                endX - dx * 0.07f, endY - dy * 0.07f);
        canvas.drawPath(path, paint);

        paint.setStrokeWidth(1.5f);
        paint.setColor(withAlpha(leafVein, 220));
        path.reset();
        path.moveTo(startX, startY);
        path.quadTo(midX, midY, endX, endY);
        canvas.drawPath(path, paint);

        if (veins) {
            for (int i = 1; i <= 4; i++) {
                float t = i / 5f;
                float vx = startX + dx * t;
                float vy = startY + dy * t;
                float side = (i % 2 == 0) ? 1f : -1f;
                path.reset();
                path.moveTo(vx, vy);
                path.quadTo(vx + px * 0.38f, vy + py * 0.38f,
                        vx + px * side * 0.77f, vy + py * side * 0.77f);
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(vx, vy);
                path.quadTo(vx - px * 0.38f, vy - py * 0.38f,
                        vx - px * side * 0.77f, vy - py * side * 0.77f);
                canvas.drawPath(path, paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawMatureAtmosphere(Canvas canvas, float cx, float groundY,
                                      float scale, long now) {
        float pulse = 0.5f + 0.5f * (float) Math.sin((now - animationStart) / 620.0);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.4f + pulse * 1.2f));
        paint.setColor(withAlpha(gold, 55 + (int) (35f * pulse)));
        oval.set(cx - 78f * scale, groundY - 315f * scale,
                cx + 78f * scale, groundY - 250f * scale);
        canvas.drawArc(oval, 192f, 154f, false, paint);
        paint.setStyle(Paint.Style.FILL);

        paint.setColor(withAlpha(goldLight, 90 + (int) (55f * pulse)));
        float r = dp(1.1f + pulse * 1.3f);
        canvas.drawCircle(cx - 58f * scale, groundY - 360f * scale, r, paint);
        canvas.drawCircle(cx + 62f * scale, groundY - 410f * scale, r * 0.8f, paint);
        canvas.drawCircle(cx + 3f * scale, groundY - 510f * scale, r, paint);
        canvas.drawCircle(cx - 88f * scale, groundY - 455f * scale, r * 0.75f, paint);
    }

    private void drawFloatingLeaves(Canvas canvas, float cx, float groundY,
                                    float scale, long now) {
        float phase = (now - animationStart) / 950f;
        for (int i = 0; i < 4; i++) {
            float angle = phase + i * 1.57f;
            float x = cx + (float) Math.sin(angle) * dp(18f + i * 9f);
            float y = groundY - scale * (330f + (float) Math.cos(angle) * 38f);
            canvas.save();
            canvas.translate(x, y);
            canvas.rotate((float) Math.sin(angle * 0.7f) * 35f);
            drawLeaf(canvas, 0f, dp(5f), dp(12f), dp(-6f), dp(4f), false);
            canvas.restore();
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
