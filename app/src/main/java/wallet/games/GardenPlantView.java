package wallet.games;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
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
 * is rendered over the static field and animated with a bitmap mesh. The roots stay
 * anchored while the upper plant flexes; touch adds a brief perspective turn to
 * reveal the side of the mature Bát Nhã bud.
 */
public final class GardenPlantView extends View {
    private static final int MESH_X = 16;
    private static final int MESH_Y = 36;
    private static final float ANCHOR_RATIO = 0.80f;

    private final Paint pixelPaint = new Paint();
    private final Paint effectPaint = new Paint();
    private final Paint budDepthPaint = new Paint();
    private final Path budSidePath = new Path();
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

        budDepthPaint.setAntiAlias(false);
        budDepthPaint.setFilterBitmap(false);
        budDepthPaint.setDither(false);
        budDepthPaint.setStyle(Paint.Style.FILL);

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

    /** Rotates the plant briefly in perspective while keeping its roots anchored. */
    public void playTapEffect() {
        tapDirection = lastTapX < getWidth() * 0.5f ? -1f : 1f;
        tapAnimationStart = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) return;

        // The garden field remains static; only the plant sprite is animated.
        if (backgroundBitmap != null) {
            backgroundRect.set(0f, 0f, width, height);
            canvas.drawBitmap(backgroundBitmap, null, backgroundRect, pixelPaint);
        }

        if (planted && plantBitmap != null) {
            updatePlantBounds();
            long now = SystemClock.uptimeMillis();
            float wind = (float) Math.sin((now - animationStart) / 2050.0) * dp(1.6f);
            float tapBend = 0f;
            float tapYaw = 0f;
            if (tapAnimationStart > 0L) {
                float tapProgress = (now - tapAnimationStart) / 920f;
                if (tapProgress < 1f) {
                    float damped = (float) Math.exp(-3.0f * tapProgress);
                    float oscillation = (float) Math.sin(tapProgress * Math.PI * 2.0f);
                    // A short, damped turn gives the bud a visible side profile without
                    // making the whole plant look as if it were being bent over.
                    tapBend = tapDirection * dp(9f) * damped * oscillation;
                    tapYaw = tapDirection * 0.42f * damped * oscillation;
                } else {
                    tapAnimationStart = 0L;
                }
            }

            // Mature Bát Nhã buds gently breathe; younger growth stages stay still.
            float bloomBreath = stage == 5
                    ? (float) Math.sin((now - animationStart) / 780.0) : 0f;
            drawBentPlant(canvas, wind + tapBend, bloomBreath, tapYaw);
            if (tapAnimationStart > 0L) postInvalidateOnAnimation();
            // Keep the subtle idle wind/breath animation alive without moving the field.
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

    /**
     * Draws the original sprite through a finer mesh. Yaw compresses the plant in
     * perspective and slightly offsets the near/far edges; the mature bud turns a
     * little farther than the stem so its green side sheath becomes visible.
     */
    private void drawBentPlant(Canvas canvas, float bendAmount,
                               float bloomBreath, float yawAngle) {
        int bitmapWidth = plantBitmap.getWidth();
        int bitmapHeight = plantBitmap.getHeight();
        float drawScaleX = plantRect.width() / bitmapWidth;
        float drawScaleY = plantRect.height() / bitmapHeight;
        float flexBoundary = bitmapHeight * ANCHOR_RATIO;
        float centerX = bitmapWidth * 0.5f;
        float budPivotY = bitmapHeight * 0.175f;

        for (int row = 0; row <= MESH_Y; row++) {
            float srcY = bitmapHeight * row / (float) MESH_Y;
            float flex = Math.max(0f, Math.min(1f, (flexBoundary - srcY) / flexBoundary));
            float displacement = bendAmount * flex * flex;
            float bodyRotationWeight = 1f - smoothStep(
                    bitmapHeight * 0.70f, bitmapHeight * 0.98f, srcY);
            float verticalBudWeight = 1f - smoothStep(
                    bitmapHeight * 0.30f, bitmapHeight * 0.39f, srcY);

            for (int col = 0; col <= MESH_X; col++) {
                float srcX = bitmapWidth * col / (float) MESH_X;
                float dx = srcX - centerX;
                float horizontalBudWeight = 1f - smoothStep(
                        bitmapWidth * 0.15f, bitmapWidth * 0.235f, Math.abs(dx));
                float budWeight = verticalBudWeight * horizontalBudWeight;

                // The stem and leaves turn as one plant. The bud has an additional
                // yaw component, revealing a little of its side instead of merely
                // sliding the whole sprite left or right.
                float localYaw = yawAngle * (0.62f * bodyRotationWeight
                        + 0.78f * budWeight);
                float cosYaw = (float) Math.cos(localYaw);
                float sinYaw = (float) Math.sin(localYaw);

                float adjustedX = centerX + dx * cosYaw;
                // A tiny depth parallax and vertical skew make the near edge read as
                // a side surface. They fade out before the leaves and roots.
                adjustedX += sinYaw * (srcY - budPivotY) * 0.035f * budWeight;
                float adjustedY = srcY - dx * sinYaw * 0.075f * budWeight;

                // Slow open/close pulse, localized to the green bud and its yellow V.
                float widthPulse = 1f + bloomBreath * 0.026f * budWeight;
                float heightPulse = 1f - bloomBreath * 0.016f * budWeight;
                adjustedX = centerX + (adjustedX - centerX) * widthPulse;
                adjustedY = budPivotY + (adjustedY - budPivotY) * heightPulse;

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

        if (Math.abs(yawAngle) > 0.025f && stage >= 4) {
            drawBudSideDepth(canvas, yawAngle, bendAmount);
        }
    }

    /** Adds a restrained dark-green side plane while the bud is turning. */
    private void drawBudSideDepth(Canvas canvas, float yawAngle, float bendAmount) {
        float amount = Math.min(1f, Math.abs((float) Math.sin(yawAngle)) / 0.30f);
        float side = yawAngle > 0f ? 1f : -1f;
        float cx = plantRect.centerX() + bendAmount * 0.72f;
        float top = plantRect.top + plantRect.height() * 0.045f;
        float budHeight = plantRect.height() * 0.31f;
        float halfWidth = plantRect.width() * 0.165f;
        float faceWidth = plantRect.width() * 0.035f * amount;
        if (faceWidth < dp(0.6f)) return;

        budSidePath.reset();
        budSidePath.moveTo(cx + side * halfWidth * 0.58f, top + budHeight * 0.12f);
        budSidePath.cubicTo(
                cx + side * halfWidth * 1.02f, top + budHeight * 0.22f,
                cx + side * halfWidth * 1.05f, top + budHeight * 0.62f,
                cx + side * halfWidth * 0.66f, top + budHeight * 0.91f);
        budSidePath.lineTo(cx + side * (halfWidth * 0.66f - faceWidth),
                top + budHeight * 0.80f);
        budSidePath.cubicTo(
                cx + side * (halfWidth * 0.92f - faceWidth), top + budHeight * 0.58f,
                cx + side * (halfWidth * 0.88f - faceWidth), top + budHeight * 0.30f,
                cx + side * (halfWidth * 0.48f - faceWidth), top + budHeight * 0.17f);
        budSidePath.close();

        budDepthPaint.setStyle(Paint.Style.FILL);
        budDepthPaint.setColor(Color.argb((int) (62f * amount), 3, 55, 22));
        canvas.drawPath(budSidePath, budDepthPaint);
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
