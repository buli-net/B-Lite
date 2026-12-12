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
 * The meadow and every plant growth stage are separate PNG resources. The plant
 * uses its original Bát Nhã sprite; wind and touch rotate the upper plant gently
 * around the stem/root junction while the lower roots remain anchored.
 */
public final class GardenPlantView extends View {
    private static final int MESH_X = 12;
    private static final int MESH_Y = 32;
    private static final float ANCHOR_RATIO = 0.82f;

    private final Paint pixelPaint = new Paint();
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
        } else if (!touchStartedOnGarden) {
            return false;
        } else if (action == MotionEvent.ACTION_MOVE) {
            lastTapX = event.getX();
            if (!isInteractivePoint(event.getX(), event.getY())) cancelLongPress();
        } else if (action == MotionEvent.ACTION_UP) {
            lastTapX = event.getX();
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
            float upperPlantBottom = plantRect.top + plantRect.height() * 0.72f;
            return x >= plantRect.left - margin && x <= plantRect.right + margin
                    && y >= plantRect.top - margin && y <= upperPlantBottom + margin;
        }

        // Empty garden: taps and long presses are accepted over the central soil plot.
        return x >= width * 0.12f && x <= width * 0.88f
                && y >= height * 0.64f && y <= height * 0.93f;
    }

    /** Called after a short tap; the top of the plant swings away from the touch. */
    public void playTapEffect() {
        if (!planted || plantBitmap == null) return;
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

        if (backgroundBitmap != null) {
            backgroundRect.set(0f, 0f, width, height);
            canvas.drawBitmap(backgroundBitmap, null, backgroundRect, pixelPaint);
        }

        if (planted && plantBitmap != null) {
            updatePlantBounds();
            long now = SystemClock.uptimeMillis();
            float windAngle = (float) Math.sin((now - animationStart) / 2100.0) * 0.009f;
            float tapAngle = 0f;
            float tapProgress = 1f;
            if (tapAnimationStart > 0L) {
                tapProgress = (now - tapAnimationStart) / 860f;
                if (tapProgress < 1f) {
                    float damped = (float) Math.exp(-3.5f * tapProgress);
                    float oscillation = (float) Math.sin(tapProgress * Math.PI * 2.15f);
                    tapAngle = tapDirection * 0.22f * damped * oscillation;
                } else {
                    tapAnimationStart = 0L;
                }
            }

            // Only the mature bud has a very small breathing pulse. No paint, glow,
            // replacement petals, or synthetic side patches are drawn over the sprite.
            float budBreath = stage == 5
                    ? (float) Math.sin((now - animationStart) / 1050.0) : 0f;
            drawBentPlant(canvas, windAngle + tapAngle, tapAngle, budBreath);
            postInvalidateOnAnimation();
        }
    }

    /**
     * Applies a restrained side-to-side rotation to the original sprite mesh.
     * The upper leaves, stem and Bát Nhã bud turn together; the root end remains
     * fixed. The small local bud turn adds depth without painting fake edges.
     */
    private void drawBentPlant(Canvas canvas, float leanAngle,
                               float tapAngle, float budBreath) {
        int bitmapWidth = plantBitmap.getWidth();
        int bitmapHeight = plantBitmap.getHeight();
        float scaleX = plantRect.width() / bitmapWidth;
        float scaleY = plantRect.height() / bitmapHeight;
        float centerX = bitmapWidth * 0.5f;
        float pivotY = bitmapHeight * ANCHOR_RATIO;
        float flexStart = bitmapHeight * 0.62f;
        float flexEnd = bitmapHeight * 0.82f;
        float budPivotY = bitmapHeight * 0.34f;
        float budEndY = bitmapHeight * 0.40f;

        for (int row = 0; row <= MESH_Y; row++) {
            float srcY = bitmapHeight * row / (float) MESH_Y;
            float bodyWeight = 1f - smoothStep(flexStart, flexEnd, srcY);
            float localAngle = leanAngle * bodyWeight;
            float cos = (float) Math.cos(localAngle);
            float sin = (float) Math.sin(localAngle);

            float budWeight = 1f - smoothStep(budPivotY, budEndY, srcY);
            float budAngle = tapAngle * 0.38f * budWeight;
            float budCos = (float) Math.cos(budAngle);
            float budSin = (float) Math.sin(budAngle);

            for (int col = 0; col <= MESH_X; col++) {
                float srcX = bitmapWidth * col / (float) MESH_X;
                float dx = srcX - centerX;
                float dy = srcY - pivotY;

                // Rotate around the root/stem junction, with a smooth fade through
                // the lower roots so they remain planted in the soil.
                float x = centerX + dx * cos - dy * sin;
                float y = pivotY + dx * sin + dy * cos;

                // Give the Bát Nhã bud a tiny extra sideways turn. Existing sprite
                // shading supplies the side detail; no white or dark overlay is added.
                float budDx = x - centerX;
                float budDy = y - budPivotY;
                float budX = centerX + budDx * budCos - budDy * budSin;
                float budY = budPivotY + budDx * budSin + budDy * budCos;
                x += (budX - x) * budWeight;
                y += (budY - y) * budWeight;

                // Soft breathing is limited to the mature green bud and its yellow V.
                float widthPulse = 1f + budBreath * 0.012f * budWeight;
                float heightPulse = 1f - budBreath * 0.008f * budWeight;
                x = centerX + (x - centerX) * widthPulse;
                y = budPivotY + (y - budPivotY) * heightPulse;

                int index = (row * (MESH_X + 1) + col) * 2;
                meshVertices[index] = plantRect.left + x * scaleX;
                meshVertices[index + 1] = plantRect.top + y * scaleY;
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

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
