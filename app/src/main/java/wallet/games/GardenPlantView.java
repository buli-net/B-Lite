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
 * Pixel-art garden renderer.
 *
 * Growth stages and the mature plant's turn frames are separate sprites taken
 * from the garden artwork atlas. The mature plant uses the supplied side-view
 * frames for a short, perspective-like turn when touched.
 */
public final class GardenPlantView extends View {
    private static final int MESH_X = 8;
    private static final int MESH_Y = 24;
    private static final float ANCHOR_RATIO = 0.80f;
    private static final long TURN_DURATION_MS = 900L;

    // Polygon around the stationary root crown and soil mound, in sprite coordinates.
    // Only this part of the original mature sprite is overlaid during a turn.
    private static final float[] FIXED_BASE_CONTOUR = {
            0.00f, 0.845f, 0.08f, 0.833f, 0.18f, 0.810f,
            0.28f, 0.780f, 0.38f, 0.755f, 0.46f, 0.720f,
            0.50f, 0.700f, 0.54f, 0.720f, 0.62f, 0.755f,
            0.72f, 0.780f, 0.82f, 0.810f, 0.92f, 0.833f,
            1.00f, 0.845f, 1.00f, 0.925f, 0.94f, 0.955f,
            0.82f, 0.970f, 0.68f, 0.980f, 0.52f, 0.985f,
            0.38f, 0.980f, 0.22f, 0.970f, 0.10f, 0.950f,
            0.02f, 0.925f, 0.00f, 0.900f
    };

    private static final int[] TURN_RIGHT = {
            0, 1, 2, 3, 4, 5, 6, 5, 4, 3, 2, 1, 0
    };
    private static final int[] TURN_LEFT = {
            6, 5, 4, 3, 2, 1, 0, 1, 2, 3, 4, 5, 6
    };

    private final Paint pixelPaint = new Paint();
    private final RectF backgroundRect = new RectF();
    private final RectF plantRect = new RectF();
    private final RectF frameRect = new RectF();
    private final Path fixedBasePath = new Path();
    private final float[] meshVertices = new float[(MESH_X + 1) * (MESH_Y + 1) * 2];
    private final Bitmap[] plantStages = new Bitmap[6];
    private final Bitmap[] matureTurnFrames = new Bitmap[7];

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

        matureTurnFrames[0] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_turn_1);
        matureTurnFrames[1] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_turn_2);
        matureTurnFrames[2] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_turn_3);
        matureTurnFrames[3] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_turn_4);
        matureTurnFrames[4] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_turn_5);
        matureTurnFrames[5] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_turn_6);
        matureTurnFrames[6] = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_plant_turn_7);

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

        return x >= width * 0.12f && x <= width * 0.88f
                && y >= height * 0.64f && y <= height * 0.93f;
    }

    /** A short tap turns the mature plant to the side and settles it back to front. */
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

        if (!planted || plantBitmap == null) return;

        updatePlantBounds();
        long now = SystemClock.uptimeMillis();
        long tapElapsed = tapAnimationStart > 0L ? now - tapAnimationStart : 0L;
        boolean tapActive = tapAnimationStart > 0L && tapElapsed < TURN_DURATION_MS;

        if (tapActive && stage == 5 && hasTurnFrames()) {
            float progress = tapElapsed / (float) TURN_DURATION_MS;
            drawMatureTurnFrame(canvas, progress);
        } else if (stage == 5) {
            float wind = (float) Math.sin((now - animationStart) / 2100.0) * dp(1.2f);
            drawBreathingMaturePlant(canvas, wind, now);
        } else {
            float wind = (float) Math.sin((now - animationStart) / 1850.0) * dp(1.8f);
            float tap = 0f;
            if (tapActive) {
                float progress = tapElapsed / (float) TURN_DURATION_MS;
                float envelope = (float) Math.sin(Math.PI * progress);
                tap = tapDirection * dp(8f) * envelope;
            }
            drawBentPlant(canvas, wind + tap);
        }

        if (tapAnimationStart > 0L && tapElapsed >= TURN_DURATION_MS) {
            tapAnimationStart = 0L;
        }

        // The subtle wind and mature-bud breathing are continuously animated.
        postInvalidateOnAnimation();
    }

    private boolean hasTurnFrames() {
        for (Bitmap frame : matureTurnFrames) {
            if (frame == null) return false;
        }
        return true;
    }

    private void drawMatureTurnFrame(Canvas canvas, float progress) {
        int[] sequence = tapDirection >= 0f ? TURN_RIGHT : TURN_LEFT;
        float position = Math.max(0f, Math.min(1f, progress)) * (sequence.length - 1);
        int frameIndex = sequence[Math.min(sequence.length - 1,
                Math.max(0, Math.round(position)))];
        Bitmap frame = matureTurnFrames[frameIndex];

        // Keep the image anchored to the root center; do not translate the whole plant.
        float drawHeight = plantRect.height();
        float drawWidth = drawHeight * frame.getWidth() / (float) frame.getHeight();
        float centerX = plantRect.centerX();
        frameRect.set(centerX - drawWidth * 0.5f, plantRect.top,
                centerX + drawWidth * 0.5f, plantRect.bottom);
        canvas.drawBitmap(frame, null, frameRect, pixelPaint);

        // Turn sprites contain their own moving roots. Cover that region with the
        // original mature sprite so the root crown, roots and soil remain stationary.
        drawStationaryRootBase(canvas);
    }

    private void drawStationaryRootBase(Canvas canvas) {
        fixedBasePath.reset();
        for (int i = 0; i < FIXED_BASE_CONTOUR.length; i += 2) {
            float x = plantRect.left + plantRect.width() * FIXED_BASE_CONTOUR[i];
            float y = plantRect.top + plantRect.height() * FIXED_BASE_CONTOUR[i + 1];
            if (i == 0) fixedBasePath.moveTo(x, y);
            else fixedBasePath.lineTo(x, y);
        }
        fixedBasePath.close();

        int saveCount = canvas.save();
        canvas.clipPath(fixedBasePath);
        canvas.drawBitmap(plantBitmap, null, plantRect, pixelPaint);
        canvas.restoreToCount(saveCount);
    }

    private void drawBreathingMaturePlant(Canvas canvas, float sway, long now) {
        float breath = (float) Math.sin((now - animationStart) / 2450.0) * 0.020f;
        drawBentPlant(canvas, sway, breath);
    }

    private void drawBentPlant(Canvas canvas, float bendAmount) {
        drawBentPlant(canvas, bendAmount, 0f);
    }

    private void drawBentPlant(Canvas canvas, float bendAmount, float budBreath) {
        int bitmapWidth = plantBitmap.getWidth();
        int bitmapHeight = plantBitmap.getHeight();
        float scaleX = plantRect.width() / bitmapWidth;
        float scaleY = plantRect.height() / bitmapHeight;
        float flexBoundary = bitmapHeight * ANCHOR_RATIO;

        for (int row = 0; row <= MESH_Y; row++) {
            float srcY = bitmapHeight * row / (float) MESH_Y;
            float flex = Math.max(0f, Math.min(1f, (flexBoundary - srcY) / flexBoundary));
            float displacement = bendAmount * flex * flex;
            float dstY = plantRect.top + srcY * scaleY;
            float budBoundary = bitmapHeight * 0.46f;
            float budFlex = stage == 5 && srcY < budBoundary
                    ? 1f - (srcY / budBoundary) : 0f;
            budFlex *= budFlex;

            for (int col = 0; col <= MESH_X; col++) {
                float srcX = bitmapWidth * col / (float) MESH_X;
                float budWidthChange = (srcX - bitmapWidth * 0.5f)
                        * budBreath * budFlex;
                float budHeightChange = (srcY - budBoundary)
                        * budBreath * 0.55f * budFlex;
                int index = (row * (MESH_X + 1) + col) * 2;
                meshVertices[index] = plantRect.left + srcX * scaleX
                        + displacement + budWidthChange * scaleX;
                meshVertices[index + 1] = dstY + budHeightChange * scaleY;
            }
        }

        pixelPaint.setAntiAlias(false);
        pixelPaint.setFilterBitmap(false);
        pixelPaint.setDither(false);
        canvas.drawBitmapMesh(plantBitmap, MESH_X, MESH_Y,
                meshVertices, 0, null, 0, pixelPaint);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
