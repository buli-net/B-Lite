package wallet.games;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import wallet.main.R;

/**
 * Layered pixel-art garden renderer.
 *
 * The meadow and every plant growth stage are separate PNG resources.  The plant
 * is rendered over the static field and bent with a bitmap mesh; the bottom 20%
 * of the sprite (root/base area) remains anchored while the upper 80% flexes.
 */
public final class GardenPlantView extends View {
    private static final int MESH_X = 12;
    private static final int MESH_Y = 32;
    private static final float ANCHOR_RATIO = 0.80f;

    private final Paint pixelPaint = new Paint();
    private final Paint effectPaint = new Paint();
    private final RectF backgroundRect = new RectF();
    private final RectF plantRect = new RectF();
    private final float[] meshVertices = new float[(MESH_X + 1) * (MESH_Y + 1) * 2];
    private final Bitmap[] plantStages = new Bitmap[6];

    private Bitmap backgroundBitmap;
    private Bitmap plantBitmap;
    private int stage;
    private boolean planted;

    private boolean touchStartedOnGarden;
    private float lastTapX;
    private float lastTapY;
    private float tapDirection = 1f;
    private long animationStart;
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
        setClickable(true);
        setLongClickable(true);
        setFocusable(false);
        setBackgroundColor(Color.TRANSPARENT);
        setForeground(null);

        pixelPaint.setAntiAlias(false);
        pixelPaint.setFilterBitmap(false);
        pixelPaint.setDither(false);

        effectPaint.setAntiAlias(false);
        effectPaint.setFilterBitmap(false);
        effectPaint.setDither(false);
        effectPaint.setStyle(Paint.Style.STROKE);
        effectPaint.setStrokeCap(Paint.Cap.SQUARE);

        backgroundBitmap = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_field_background);
        plantStages[1] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_stage_1);
        plantStages[2] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_stage_2);
        plantStages[3] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_stage_3);
        plantStages[4] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_stage_4);
        plantStages[5] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_stage_5);

        animationStart = SystemClock.uptimeMillis();
    }

    public void setPlantState(boolean hasPlant, int growthStage, int growthPercent) {
        int safeStage = Math.max(0, Math.min(5, growthStage));
        int safeProgress = Math.max(0, Math.min(100, growthPercent));
        boolean spriteChanged = planted != hasPlant || stage != safeStage;
        planted = hasPlant;
        stage = safeStage;
        if (spriteChanged) {
            plantBitmap = planted && stage > 0 ? plantStages[stage] : null;
            updatePlantBounds();
        }
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updatePlantBounds();
    }

    private void updatePlantBounds() {
        plantRect.setEmpty();
        if (!planted || plantBitmap == null || getWidth() <= 0 || getHeight() <= 0) return;

        float targetHeightFraction;
        switch (stage) {
            case 1: targetHeightFraction = 0.18f; break;
            case 2: targetHeightFraction = 0.29f; break;
            case 3: targetHeightFraction = 0.41f; break;
            case 4: targetHeightFraction = 0.55f; break;
            default: targetHeightFraction = 0.72f; break;
        }

        float targetHeight = getHeight() * targetHeightFraction;
        float targetWidth = getWidth() * 0.90f;
        float scale = Math.min(targetHeight / plantBitmap.getHeight(),
                targetWidth / plantBitmap.getWidth());
        float drawWidth = plantBitmap.getWidth() * scale;
        float drawHeight = plantBitmap.getHeight() * scale;
        float centerX = getWidth() * 0.5f;
        float groundY = getHeight() * 0.875f;
        plantRect.set(centerX - drawWidth * 0.5f, groundY - drawHeight,
                centerX + drawWidth * 0.5f, groundY);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touchStartedOnGarden = isInteractivePoint(event.getX(), event.getY());
            if (!touchStartedOnGarden) return false;
            lastTapX = event.getX();
            lastTapY = event.getY();
        } else if (!touchStartedOnGarden) {
            return false;
        } else if (action == MotionEvent.ACTION_MOVE) {
            lastTapX = event.getX();
            lastTapY = event.getY();
            if (!isInteractivePoint(event.getX(), event.getY())) cancelLongPress();
        } else if (action == MotionEvent.ACTION_UP) {
            lastTapX = event.getX();
            lastTapY = event.getY();
        }

        boolean handled = super.onTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            touchStartedOnGarden = false;
        }
        return handled;
    }

    private boolean isInteractivePoint(float x, float y) {
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) return false;

        if (planted && plantBitmap != null && !plantRect.isEmpty()) {
            float margin = dp(18f);
            return x >= plantRect.left - margin && x <= plantRect.right + margin
                    && y >= plantRect.top - margin && y <= plantRect.bottom + margin;
        }

        // Empty garden: taps and long presses are accepted over the central soil plot.
        return x >= width * 0.12f && x <= width * 0.88f
                && y >= height * 0.64f && y <= height * 0.93f;
    }

    /** Called after a short tap. Only the upper plant flexes; the root base stays fixed. */
    public void playTapEffect() {
        tapDirection = lastTapX < getWidth() * 0.5f ? 1f : -1f;
        tapAnimationStart = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) return;

        // Static, separately-authored garden environment; never moved or tinted by plant animation.
        if (backgroundBitmap != null) {
            backgroundRect.set(0f, 0f, width, height);
            canvas.drawBitmap(backgroundBitmap, null, backgroundRect, pixelPaint);
        }

        if (planted && plantBitmap != null) {
            updatePlantBounds();
            long now = SystemClock.uptimeMillis();
            float wind = (float) Math.sin((now - animationStart) / 1850.0) * dp(2.0f);
            float tap = 0f;
            float tapProgress = 1f;
            if (tapAnimationStart > 0L) {
                tapProgress = (now - tapAnimationStart) / 760f;
                if (tapProgress < 1f) {
                    float damped = (float) Math.exp(-3.7f * tapProgress);
                    float oscillation = (float) Math.sin(tapProgress * Math.PI * 2.35f);
                    tap = tapDirection * dp(28f) * damped * oscillation;
                } else {
                    tapAnimationStart = 0L;
                }
            }

            float bloomBreath = stage == 5
                    ? (float) Math.sin((now - animationStart) / 620.0) : 0f;
            drawBentPlant(canvas, wind + tap, bloomBreath);
            if (tapAnimationStart > 0L) {
                drawTapRipple(canvas, lastTapX, lastTapY, tapProgress);
            }
            // Keep the gentle wind animation alive without moving the field layer.
            postInvalidateOnAnimation();
        } else if (tapAnimationStart > 0L) {
            float elapsed = (SystemClock.uptimeMillis() - tapAnimationStart) / 520f;
            if (elapsed < 1f) {
                drawTapRipple(canvas, lastTapX, lastTapY, elapsed);
                postInvalidateOnAnimation();
            } else {
                tapAnimationStart = 0L;
            }
        }
    }

    private void drawBentPlant(Canvas canvas, float bendAmount, float bloomBreath) {
        int bitmapWidth = plantBitmap.getWidth();
        int bitmapHeight = plantBitmap.getHeight();
        float drawScaleX = plantRect.width() / bitmapWidth;
        float drawScaleY = plantRect.height() / bitmapHeight;
        float flexBoundary = bitmapHeight * ANCHOR_RATIO;
        float bloomCenterX = bitmapWidth * 0.5f;
        float bloomPivotY = bitmapHeight * 0.36f;

        for (int row = 0; row <= MESH_Y; row++) {
            float srcY = bitmapHeight * row / (float) MESH_Y;
            float flex = Math.max(0f, Math.min(1f, (flexBoundary - srcY) / flexBoundary));
            // Quadratic easing makes the curve taper smoothly into the fixed root section.
            float displacement = bendAmount * flex * flex;
            float verticalBloomWeight = 1f - smoothStep(
                    bitmapHeight * 0.29f, bitmapHeight * 0.42f, srcY);

            for (int col = 0; col <= MESH_X; col++) {
                float srcX = bitmapWidth * col / (float) MESH_X;
                float horizontalBloomWeight = 1f - smoothStep(
                        bitmapWidth * 0.17f, bitmapWidth * 0.32f,
                        Math.abs(srcX - bloomCenterX));
                float bloomWeight = verticalBloomWeight * horizontalBloomWeight;

                // Only the mature Bát Nhã bud gently expands and contracts. The effect
                // fades before reaching the side leaves, stem, or root system.
                float widthPulse = 1f + bloomBreath * 0.045f * bloomWeight;
                float heightPulse = 1f - bloomBreath * 0.027f * bloomWeight;
                float adjustedX = bloomCenterX + (srcX - bloomCenterX) * widthPulse;
                float adjustedY = bloomPivotY + (srcY - bloomPivotY) * heightPulse;

                int index = (row * (MESH_X + 1) + col) * 2;
                meshVertices[index] = plantRect.left + adjustedX * drawScaleX + displacement;
                meshVertices[index + 1] = plantRect.top + adjustedY * drawScaleY;
            }
        }

        pixelPaint.setAntiAlias(false);
        pixelPaint.setFilterBitmap(false);
        pixelPaint.setDither(false);
        canvas.drawBitmapMesh(plantBitmap, MESH_X, MESH_Y,
                meshVertices, 0, null, 0, pixelPaint);
    }

    private static float smoothStep(float edge0, float edge1, float value) {
        float t = Math.max(0f, Math.min(1f, (value - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }

    private void drawTapRipple(Canvas canvas, float x, float y, float elapsed) {
        float progressValue = Math.max(0f, Math.min(1f, elapsed));
        effectPaint.setStyle(Paint.Style.STROKE);
        effectPaint.setStrokeWidth(dp(1.5f));
        effectPaint.setColor(Color.argb((int) (100f * (1f - progressValue)),
                255, 232, 86));
        float radius = dp(5f + progressValue * 18f);
        canvas.drawCircle(x, y, radius, effectPaint);
        effectPaint.setStyle(Paint.Style.FILL);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
