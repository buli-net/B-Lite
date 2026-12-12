package wallet.games;

import android.content.Context;
import android.content.res.TypedArray;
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
 * Pixel-art garden renderer. Artwork is rasterized on a small bitmap with hard
 * pixel edges, then enlarged with nearest-neighbour sampling. The plant is a
 * separate bitmap so its upper 80% can bend while the root/base 20% stays fixed.
 */
public final class GardenPlantView extends View {
    private static final int FIELD_W = 256;
    private static final int FIELD_H = 420;
    private static final int PLANT_W = 256;
    private static final int PLANT_H = 380;
    private static final int ROOT_LINE_Y = 350;
    private static final int FLEX_START_Y = 304; // upper 80%; lower 20% remains anchored
    private static final int MESH_X = 8;
    private static final int MESH_Y = 20;

    private final Paint bitmapPaint = new Paint();
    private final Paint pixelPaint = new Paint();
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final float[] hsv = new float[3];
    private final float[] meshVertices = new float[(MESH_X + 1) * (MESH_Y + 1) * 2];

    private int themeSeed;
    private int themeBackground;
    private int themeText;
    private int fieldTop, fieldBase, fieldPatch, fieldShadow;
    private int grassDark, grassMid, grassLight;
    private int leafOutline, leafDark, leafMid, leafLight, leafHighlight, leafVein;
    private int goldDark, gold, goldLight;
    private int soilDark, soilMid, soilLight, rootDark, rootMid;
    private int stoneColor, flowerColor, shadowColor;
    private boolean darkTheme;

    private Bitmap fieldBitmap;
    private Bitmap plantBitmap;
    // Source pixels cropped directly from the supplied JX2 gameplay screenshot.
    // Kept unmodified so the mature plant retains the original silhouette and colors.
    private Bitmap jx2ReferenceScene;
    private final Paint referenceScenePaint = new Paint();
    private int referenceGrassColor = Color.rgb(139, 143, 47);
    private boolean planted;
    private int stage;
    private int progress;
    private long animationStart;
    private boolean touchStartedOnTree;
    private float lastTapX;
    private float lastTapY;
    private long tapAnimationStart;
    private float tapDirection = 1f;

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
        bitmapPaint.setAntiAlias(false);
        bitmapPaint.setFilterBitmap(false);
        bitmapPaint.setDither(false);
        pixelPaint.setAntiAlias(false);
        pixelPaint.setFilterBitmap(false);
        pixelPaint.setDither(false);
        pixelPaint.setStrokeCap(Paint.Cap.SQUARE);
        pixelPaint.setStrokeJoin(Paint.Join.MITER);
        animationStart = SystemClock.uptimeMillis();
        referenceScenePaint.setAntiAlias(false);
        referenceScenePaint.setFilterBitmap(false);
        referenceScenePaint.setDither(false);
        jx2ReferenceScene = BitmapFactory.decodeResource(
                getResources(), R.drawable.garden_jx2_reference_scene);
        if (jx2ReferenceScene != null) {
            referenceGrassColor = jx2ReferenceScene.getPixel(
                    Math.max(0, jx2ReferenceScene.getWidth() - 6),
                    jx2ReferenceScene.getHeight() / 2);
        }
        resolveThemePalette();
        rebuildArtwork();
    }

    public void setPlantState(boolean hasPlant, int growthStage, int growthPercent) {
        int safeStage = Math.max(0, Math.min(5, growthStage));
        int safeProgress = Math.max(0, Math.min(100, growthPercent));
        boolean artworkChanged = planted != hasPlant || stage != safeStage;
        planted = hasPlant;
        stage = safeStage;
        progress = safeProgress;
        if (artworkChanged) rebuildPlantBitmap();
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touchStartedOnTree = isInteractivePoint(event.getX(), event.getY());
            if (!touchStartedOnTree) return false;
            lastTapX = event.getX();
            lastTapY = event.getY();
        } else if (!touchStartedOnTree) {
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
            touchStartedOnTree = false;
        }
        return handled;
    }

    /** Called by the click listener after a short tap; a long-press opens the dialogue instead. */
    public void playTapEffect() {
        tapDirection = lastTapX < getWidth() * 0.5f ? 1f : -1f;
        tapAnimationStart = SystemClock.uptimeMillis();
        invalidate();
        postInvalidateOnAnimation();
    }

    private boolean isInteractivePoint(float x, float y) {
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) return false;
        float cx = width * 0.5f;
        float groundY = height * 0.845f;
        if (planted && stage >= 4 && jx2ReferenceScene != null) {
            float sceneHeight = width * jx2ReferenceScene.getHeight()
                    / (float) jx2ReferenceScene.getWidth();
            float sceneTop = (height - sceneHeight) * 0.5f;
            if (y < sceneTop || y > sceneTop + sceneHeight) return false;
            // Map the touch to the original screenshot crop and accept the
            // actual plant silhouette zones, not the whole grass background.
            float sx = x * jx2ReferenceScene.getWidth() / width;
            float sy = (y - sceneTop) * jx2ReferenceScene.getHeight() / sceneHeight;
            boolean bud = sx >= 270f && sx <= 565f && sy >= 86f && sy <= 445f;
            boolean sideLeaves = sy >= 395f && sy <= 680f
                    && ((sx >= 0f && sx <= 375f) || (sx >= 420f && sx <= 850f));
            boolean stem = sx >= 340f && sx <= 490f && sy >= 400f && sy <= 770f;
            boolean roots = sx >= 115f && sx <= 785f && sy >= 660f && sy <= 960f;
            return bud || sideLeaves || stem || roots;
        }
        if (!planted) {
            return Math.abs(x - cx) <= Math.min(width * 0.40f, dp(170f))
                    && y >= groundY - dp(58f) && y <= groundY + dp(52f);
        }
        float scale = getPlantScale(width, height);
        float visibleHeight = (stage <= 1 ? 150f : stage == 2 ? 205f : PLANT_H) * scale;
        float halfWidth = (stage <= 2 ? 82f : 126f) * scale;
        return x >= cx - halfWidth && x <= cx + halfWidth
                && y >= groundY - visibleHeight - dp(12f)
                && y <= groundY + dp(46f);
    }

    @Override
    protected void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        resolveThemePalette();
        rebuildArtwork();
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
        float hue = hsv[0];
        float saturation = Math.max(0.42f, hsv[1]);
        float greenHue = wrapHue(hue - 32f);
        float grassHue = wrapHue(greenHue + 13f);
        float yellowHue = wrapHue(hue - 116f);
        float earthHue = wrapHue(hue - 132f);

        // Every shade is derived from the active app accent; no independent RGB theme is used.
        leafOutline = tone(greenHue - 5f, Math.max(0.70f, saturation), darkTheme ? 0.16f : 0.19f);
        leafDark = tone(greenHue, Math.max(0.78f, saturation), darkTheme ? 0.25f : 0.29f);
        leafMid = tone(greenHue + 2f, Math.max(0.72f, saturation), darkTheme ? 0.40f : 0.50f);
        leafLight = tone(greenHue + 7f, Math.max(0.62f, saturation * 0.95f), darkTheme ? 0.56f : 0.69f);
        leafHighlight = tone(greenHue + 12f, Math.max(0.48f, saturation * 0.78f), darkTheme ? 0.73f : 0.89f);
        leafVein = tone(greenHue - 4f, Math.max(0.66f, saturation), darkTheme ? 0.31f : 0.40f);

        goldDark = tone(yellowHue, Math.max(0.62f, saturation), darkTheme ? 0.48f : 0.62f);
        gold = tone(yellowHue + 4f, Math.max(0.72f, saturation), darkTheme ? 0.70f : 0.86f);
        goldLight = tone(yellowHue + 7f, Math.max(0.42f, saturation * 0.72f), darkTheme ? 0.82f : 0.96f);

        fieldTop = tone(grassHue + 4f, Math.max(0.34f, saturation * 0.66f), darkTheme ? 0.30f : 0.72f);
        fieldBase = tone(grassHue, Math.max(0.42f, saturation * 0.82f), darkTheme ? 0.37f : 0.82f);
        fieldPatch = tone(grassHue + 8f, Math.max(0.40f, saturation * 0.88f), darkTheme ? 0.43f : 0.89f);
        fieldShadow = tone(grassHue - 8f, Math.max(0.50f, saturation), darkTheme ? 0.22f : 0.45f);
        grassDark = tone(greenHue - 7f, Math.max(0.65f, saturation), darkTheme ? 0.21f : 0.31f);
        grassMid = tone(greenHue + 2f, Math.max(0.62f, saturation), darkTheme ? 0.34f : 0.49f);
        grassLight = tone(greenHue + 8f, Math.max(0.48f, saturation * 0.82f), darkTheme ? 0.50f : 0.69f);

        soilDark = tone(earthHue, 0.62f, darkTheme ? 0.19f : 0.31f);
        soilMid = tone(earthHue + 4f, 0.55f, darkTheme ? 0.30f : 0.47f);
        soilLight = tone(earthHue + 9f, 0.42f, darkTheme ? 0.39f : 0.63f);
        rootDark = tone(earthHue - 5f, 0.65f, darkTheme ? 0.16f : 0.24f);
        rootMid = tone(earthHue + 3f, 0.54f, darkTheme ? 0.32f : 0.44f);

        stoneColor = blend(secondary, soilLight, 0.62f);
        flowerColor = blend(themeText, goldLight, 0.62f);
        shadowColor = blend(fieldShadow, soilDark, 0.55f);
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

    private static int alpha(int color, int value) {
        return (color & 0x00ffffff) | ((Math.max(0, Math.min(255, value)) & 0xff) << 24);
    }

    private void rebuildArtwork() {
        fieldBitmap = createFieldBitmap();
        rebuildPlantBitmap();
    }

    private void rebuildPlantBitmap() {
        if (!planted || stage <= 0 || stage >= 4) {
            plantBitmap = null;
            return;
        }
        plantBitmap = createPlantBitmap(stage);
    }

    private Bitmap createFieldBitmap() {
        Bitmap bitmap = Bitmap.createBitmap(FIELD_W, FIELD_H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bitmap);
        Paint p = pixelPaint;
        p.setStyle(Paint.Style.FILL);
        p.setColor(fieldBase);
        c.drawColor(fieldBase);

        // Large, irregular pixel clusters create a continuous grass field, not a flat oval.
        for (int y = 0; y < FIELD_H; y += 4) {
            int mix = ((y / 4) % 5 == 0) ? fieldTop : fieldBase;
            p.setColor(alpha(mix, darkTheme ? 35 : 24));
            c.drawRect(0, y, FIELD_W, y + 2, p);
        }
        for (int i = 0; i < 95; i++) {
            int x = (i * 73 + 19) % FIELD_W;
            int y = (i * 127 + 37) % FIELD_H;
            int size = 2 + (i % 4);
            int color = (i % 5 == 0) ? grassLight : (i % 3 == 0 ? fieldPatch : grassDark);
            p.setColor(alpha(color, 35 + (i % 4) * 13));
            c.drawRect(x, y, x + size * 2, y + 1 + (i % 3), p);
            if (i % 3 == 0) c.drawRect(x + size, y + 2, x + size * 2, y + 4, p);
        }

        drawPixelPatch(c, 34, 84, 48, 17);
        drawPixelPatch(c, 208, 118, 37, 14);
        drawPixelPatch(c, 43, 264, 39, 13);
        drawPixelPatch(c, 215, 290, 42, 14);
        drawPixelPatch(c, 130, 210, 30, 10);

        int[][] tufts = {
                {18, 56, 1}, {62, 35, 2}, {174, 37, 2}, {232, 92, 1},
                {20, 190, 2}, {236, 197, 1}, {47, 287, 1}, {210, 310, 2},
                {19, 385, 1}, {238, 387, 2}, {120, 58, 1}, {155, 340, 1}
        };
        for (int i = 0; i < tufts.length; i++) {
            drawPixelGrass(c, tufts[i][0], tufts[i][1], tufts[i][2]);
        }
        drawPixelRock(c, 38, 106, 20);
        drawPixelRock(c, 226, 251, 14);
        drawPixelRock(c, 48, 354, 16);
        drawPixelFlower(c, 16, 146, 3);
        drawPixelFlower(c, 235, 164, 3);
        drawPixelFlower(c, 218, 386, 3);
        drawPixelSoilMound(c);
        return bitmap;
    }

    private void drawPixelPatch(Canvas c, int cx, int cy, int rx, int ry) {
        Paint p = pixelPaint;
        for (int y = -ry; y <= ry; y += 2) {
            float ratio = 1f - (float) (y * y) / (float) (ry * ry);
            int half = Math.max(0, (int) (rx * Math.sqrt(Math.max(0f, ratio))));
            p.setColor(alpha((y % 4 == 0) ? fieldPatch : fieldTop, 42));
            c.drawRect(cx - half, cy + y, cx + half, cy + y + 2, p);
            if (half > 8) {
                p.setColor(alpha(fieldShadow, 24));
                c.drawRect(cx - half / 2, cy + y + 1, cx + half / 2, cy + y + 2, p);
            }
        }
    }

    private void drawPixelGrass(Canvas c, int x, int y, int variant) {
        Paint p = pixelPaint;
        int[][] blades = {{-9, -7, -8, -1}, {-5, -12, -4, -1}, {-1, -10, 0, -1},
                {4, -13, 3, -1}, {8, -8, 7, -1}, {12, -5, 11, -1}};
        for (int i = 0; i < blades.length; i++) {
            int[] b = blades[i];
            p.setColor((i % 2 == 0) ? grassMid : grassDark);
            c.drawRect(x + b[0], y + b[1], x + b[2] + 2, y + b[3], p);
            p.setColor(alpha(grassLight, 170));
            c.drawRect(x + b[0], y + b[1], x + b[0] + 1, y + b[1] + 3, p);
        }
        if (variant == 2) {
            p.setColor(grassLight);
            c.drawRect(x - 3, y - 15, x - 1, y - 8, p);
            c.drawRect(x + 5, y - 16, x + 7, y - 10, p);
        }
    }

    private void drawPixelRock(Canvas c, int cx, int cy, int size) {
        Paint p = pixelPaint;
        polygon(c, p, stoneColor, cx - size, cy + 3, cx - size + 4, cy - size / 2,
                cx - 3, cy - size, cx + size / 2, cy - size / 2,
                cx + size, cy + 4, cx + size / 2, cy + size / 3,
                cx - size / 2, cy + size / 3);
        polygon(c, p, alpha(themeText, darkTheme ? 58 : 35),
                cx - size + 5, cy + 1, cx - size / 3, cy - size / 2,
                cx - 1, cy - size + 5, cx + size / 5, cy - size / 3,
                cx - size / 3, cy - size / 4);
        p.setColor(alpha(soilDark, 130));
        c.drawRect(cx - size, cy + size / 3, cx + size, cy + size / 3 + 2, p);
    }

    private void drawPixelFlower(Canvas c, int x, int y, int size) {
        Paint p = pixelPaint;
        p.setColor(flowerColor);
        c.drawRect(x - size, y - 1, x + size + 1, y + 2, p);
        c.drawRect(x - 1, y - size, x + 2, y + size + 1, p);
        p.setColor(goldLight);
        c.drawRect(x, y, x + 2, y + 2, p);
    }

    private void drawPixelSoilMound(Canvas c) {
        Paint p = pixelPaint;
        int cx = FIELD_W / 2;
        int cy = 356;
        int rx = 111;
        int ry = 23;
        // A flattened, uneven patch is composited into the grass so the root bed feels grounded.
        for (int y = -ry; y <= ry; y += 2) {
            double ratio = 1.0 - (double) (y * y) / (double) (ry * ry);
            int half = (int) (rx * Math.sqrt(Math.max(0.0, ratio)));
            p.setColor(y > 8 ? soilDark : (y < -8 ? soilLight : soilMid));
            c.drawRect(cx - half, cy + y, cx + half, cy + y + 2, p);
            if (half > 18 && y < 4) {
                p.setColor(alpha(soilLight, 100));
                c.drawRect(cx - half + 8, cy + y, cx + half - 12, cy + y + 1, p);
            }
        }
        p.setColor(alpha(rootDark, 180));
        c.drawRect(cx - 99, cy + 14, cx + 94, cy + 18, p);
        p.setColor(alpha(grassMid, 190));
        c.drawRect(cx - 103, cy - 8, cx - 87, cy - 6, p);
        c.drawRect(cx + 88, cy - 9, cx + 105, cy - 7, p);
        // Small dirt grains, not decorative rings or UI-like dots.
        for (int i = 0; i < 18; i++) {
            int x = cx - 82 + (i * 37) % 164;
            int y = cy - 9 + (i * 11) % 24;
            p.setColor(alpha((i % 3 == 0) ? soilLight : soilDark, 125));
            c.drawRect(x, y, x + 2 + (i % 2), y + 1, p);
        }
    }

    private Bitmap createPlantBitmap(int plantStage) {
        Bitmap bitmap = Bitmap.createBitmap(PLANT_W, PLANT_H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bitmap);
        Paint p = pixelPaint;
        p.setStyle(Paint.Style.FILL);

        drawPixelRoots(c, plantStage);
        if (plantStage == 1) {
            drawStemPixels(c, 128, ROOT_LINE_Y, 128, 255, 7);
            drawPixelLeaf(c, 124, 298, 91, 282, 12, 0);
            drawPixelLeaf(c, 132, 298, 165, 282, 12, 0);
            drawSmallBud(c, 128, 244, 31, 48);
        } else if (plantStage == 2) {
            drawStemPixels(c, 128, ROOT_LINE_Y, 128, 199, 8);
            drawPixelBranch(c, 128, 267, 92, 247, 70, 246, 47, 249, 6);
            drawPixelBranch(c, 128, 267, 164, 247, 186, 246, 209, 249, 6);
            drawPixelLeaf(c, 94, 246, 38, 244, 16, 1);
            drawPixelLeaf(c, 162, 246, 218, 244, 16, 1);
            drawPixelLeaf(c, 111, 269, 96, 295, 12, 0);
            drawPixelLeaf(c, 145, 269, 160, 295, 12, 0);
            drawSmallBud(c, 128, 188, 42, 62);
        } else {
            float bodyScale = plantStage == 3 ? 0.72f : (plantStage == 4 ? 0.88f : 1f);
            c.save();
            c.translate(PLANT_W * 0.5f, ROOT_LINE_Y);
            c.scale(bodyScale, bodyScale);
            c.translate(-PLANT_W * 0.5f, -ROOT_LINE_Y);
            drawMaturePixelPlant(c, plantStage);
            c.restore();
        }
        return bitmap;
    }

    private void drawMaturePixelPlant(Canvas c, int plantStage) {
        // Root and basal crown: broad, low roots partly buried in the soil.
        drawStemPixels(c, 128, ROOT_LINE_Y, 128, 111, 12);
        drawPixelBranch(c, 128, 188, 104, 164, 72, 158, 28, 160, 9);
        drawPixelBranch(c, 128, 188, 152, 164, 184, 158, 228, 160, 9);
        drawPixelBranch(c, 128, 276, 108, 267, 90, 271, 72, 282, 6);
        drawPixelBranch(c, 128, 276, 148, 267, 166, 271, 184, 282, 6);

        // Large, nearly horizontal leaves with irregular edges and layered light clusters.
        drawPixelLeaf(c, 111, 166, 21, 158, 23, 2);
        drawPixelLeaf(c, 145, 166, 235, 158, 23, 2);
        drawPixelLeaf(c, 98, 173, 82, 231, 20, 2);
        drawPixelLeaf(c, 158, 173, 174, 231, 20, 2);
        drawPixelLeaf(c, 112, 276, 46, 292, 16, 1);
        drawPixelLeaf(c, 144, 276, 210, 292, 16, 1);
        if (plantStage >= 4) {
            drawPixelLeaf(c, 119, 295, 93, 315, 10, 1);
            drawPixelLeaf(c, 137, 295, 163, 315, 10, 1);
        }

        drawMatureBud(c);
        if (plantStage >= 5) {
            // A few small sepals and top highlights make the final stage distinct.
            drawPixelLeaf(c, 116, 118, 97, 132, 8, 0);
            drawPixelLeaf(c, 140, 118, 159, 132, 8, 0);
            drawPixelCluster(c, 122, 18, leafHighlight);
            drawPixelCluster(c, 133, 23, leafLight);
        }
    }

    private void drawPixelRoots(Canvas c, int plantStage) {
        Paint p = pixelPaint;
        int count = plantStage == 1 ? 2 : (plantStage == 2 ? 4 : 8);
        if (count >= 2) {
            drawRootPixels(c, new int[]{128, 337, 114, 343, 96, 347, 78, 347, 62, 351}, 7);
            drawRootPixels(c, new int[]{128, 337, 142, 343, 160, 347, 179, 347, 195, 351}, 7);
        }
        if (count >= 4) {
            drawRootPixels(c, new int[]{121, 338, 111, 348, 101, 354, 88, 357}, 4);
            drawRootPixels(c, new int[]{135, 338, 147, 348, 157, 354, 170, 357}, 4);
        }
        if (count >= 8) {
            drawRootPixels(c, new int[]{106, 345, 91, 341, 80, 335}, 3);
            drawRootPixels(c, new int[]{150, 345, 165, 341, 177, 335}, 3);
            drawRootPixels(c, new int[]{128, 340, 126, 349, 124, 354}, 4);
            drawRootPixels(c, new int[]{130, 340, 132, 349, 134, 354}, 4);
        }
        // Dark earth pixels overlap the roots near the base: roots emerge from, not sit on, the ground.
        p.setColor(alpha(soilDark, 190));
        c.drawRect(105, 344, 120, 348, p);
        c.drawRect(136, 344, 151, 348, p);
        p.setColor(alpha(rootMid, 165));
        c.drawRect(109, 341, 116, 343, p);
        c.drawRect(140, 341, 147, 343, p);
    }

    private void drawRootPixels(Canvas c, int[] pts, int width) {
        Paint p = pixelPaint;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setStrokeCap(Paint.Cap.SQUARE);
        p.setColor(rootDark);
        Path root = new Path();
        root.moveTo(pts[0], pts[1]);
        for (int i = 2; i < pts.length; i += 2) root.lineTo(pts[i], pts[i + 1]);
        c.drawPath(root, p);
        p.setStrokeWidth(Math.max(1, width / 3));
        p.setColor(rootMid);
        c.drawPath(root, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawStemPixels(Canvas c, int x0, int y0, int x1, int y1, int width) {
        Paint p = pixelPaint;
        int left = x0 - width / 2;
        int right = x0 + width / 2;
        polygon(c, p, leafOutline, left, y0, left, y1 + 5, right, y1, right + 1, y0);
        c.drawRect(left + 2, y1 + 4, right - 1, y0, paintWith(leafMid));
        c.drawRect(left + 2, y1 + 12, left + 3, y0 - 5, paintWith(leafHighlight));
        c.drawRect(right - 2, y1 + 16, right - 1, y0 - 6, paintWith(leafDark));
    }

    private void drawPixelBranch(Canvas c, int x0, int y0, int x1, int y1,
                                 int x2, int y2, int x3, int y3, int width) {
        Paint p = pixelPaint;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.SQUARE);
        p.setStrokeWidth(width + 2);
        p.setColor(leafOutline);
        Path branch = new Path();
        branch.moveTo(x0, y0);
        branch.cubicTo(x1, y1, x2, y2, x3, y3);
        c.drawPath(branch, p);
        p.setStrokeWidth(width - 2);
        p.setColor(leafMid);
        c.drawPath(branch, p);
        p.setStrokeWidth(1);
        p.setColor(leafHighlight);
        c.drawPath(branch, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawSmallBud(Canvas c, int cx, int top, int halfWidth, int height) {
        Paint p = pixelPaint;
        int bottom = top + height;
        polygon(c, p, leafOutline, cx, top, cx - halfWidth / 2, top + 12,
                cx - halfWidth, top + height / 2, cx - halfWidth / 2, bottom - 5,
                cx, bottom, cx + halfWidth / 2, bottom - 5,
                cx + halfWidth, top + height / 2, cx + halfWidth / 2, top + 12);
        polygon(c, p, leafMid, cx, top + 5, cx - halfWidth / 2 + 4, top + 16,
                cx - halfWidth + 5, top + height / 2, cx - 4, bottom - 7,
                cx + 4, bottom - 7, cx + halfWidth - 5, top + height / 2,
                cx + halfWidth / 2 - 4, top + 16);
        drawPixelV(c, cx, top + 8, halfWidth * 0.65f, height * 0.78f);
        p.setColor(leafHighlight);
        c.drawRect(cx - 1, top + 8, cx + 1, bottom - 8, p);
    }

    private void drawMatureBud(Canvas c) {
        Paint p = pixelPaint;
        // Outer bracts have a slightly uneven, tapered silhouette like the JX2 reference.
        polygon(c, p, leafOutline,
                128, 6, 116, 13, 104, 24, 95, 40, 89, 58, 88, 77,
                92, 94, 101, 108, 114, 120, 128, 128,
                142, 120, 155, 108, 164, 94, 168, 77,
                167, 58, 161, 40, 152, 24, 140, 13);
        polygon(c, p, leafDark,
                128, 12, 117, 20, 107, 31, 100, 46, 96, 63, 97, 80,
                102, 96, 113, 111, 128, 120,
                143, 111, 154, 96, 159, 80, 160, 63,
                156, 46, 149, 31, 139, 20);
        polygon(c, p, leafMid,
                128, 15, 117, 25, 109, 40, 105, 57, 107, 77,
                115, 98, 128, 113, 141, 98, 149, 77,
                151, 57, 147, 40, 139, 25);
        // Asymmetric shade blocks and highlights give the bud volume rather than a flat outline.
        polygon(c, p, leafLight, 116, 26, 106, 45, 103, 66, 107, 87, 116, 105, 121, 110, 116, 83, 111, 58);
        polygon(c, p, leafDark, 139, 25, 151, 45, 155, 65, 151, 88, 140, 108, 136, 111, 144, 83, 149, 58);
        polygon(c, p, leafOutline, 128, 15, 115, 32, 111, 54, 115, 82, 128, 111, 141, 82, 145, 54, 141, 32);
        polygon(c, p, leafDark, 128, 19, 118, 36, 117, 60, 122, 87, 128, 105, 134, 87, 139, 60, 138, 36);

        // Yellow V is a filled, tapered pixel-art band with a dark lower edge.
        drawPixelV(c, 128, 23, 29f, 95f);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.SQUARE);
        p.setStrokeWidth(2);
        p.setColor(leafHighlight);
        Path centerVein = new Path();
        centerVein.moveTo(128, 14);
        centerVein.lineTo(128, 112);
        c.drawPath(centerVein, p);
        p.setStyle(Paint.Style.FILL);
        // Short alternating vein clusters on the central blade.
        for (int y = 36; y <= 88; y += 13) {
            int span = (y < 55 ? 8 : 11);
            p.setColor((y % 2 == 0) ? leafHighlight : leafLight);
            c.drawRect(128 - span, y + 3, 128 - 2, y + 5, p);
            p.setColor(leafMid);
            c.drawRect(130, y + 3, 128 + span, y + 5, p);
        }
        // Texture clusters, deterministic and intentionally irregular.
        drawPixelCluster(c, 103, 48, leafHighlight);
        drawPixelCluster(c, 151, 72, leafLight);
        drawPixelCluster(c, 110, 91, leafLight);
        drawPixelCluster(c, 144, 42, leafHighlight);
    }

    private void drawPixelV(Canvas c, int cx, int top, float halfWidth, float depth) {
        Paint p = pixelPaint;
        int lx = (int) (cx - halfWidth);
        int rx = (int) (cx + halfWidth);
        Path v = new Path();
        v.moveTo(lx, top);
        v.lineTo(lx + 7, top - 2);
        v.lineTo(cx - 13, top + depth * 0.64f);
        v.lineTo(cx, top + depth * 0.84f);
        v.lineTo(cx + 13, top + depth * 0.64f);
        v.lineTo(rx - 7, top - 2);
        v.lineTo(rx, top + 2);
        v.lineTo(cx + 21, top + depth * 0.77f);
        v.lineTo(cx, top + depth);
        v.lineTo(cx - 21, top + depth * 0.77f);
        v.close();
        p.setColor(goldDark);
        c.drawPath(v, p);
        Path inner = new Path();
        inner.moveTo(lx + 3, top + 2);
        inner.lineTo(lx + 9, top + 1);
        inner.lineTo(cx - 9, top + depth * 0.61f);
        inner.lineTo(cx, top + depth * 0.79f);
        inner.lineTo(cx + 9, top + depth * 0.61f);
        inner.lineTo(rx - 9, top + 1);
        inner.lineTo(rx - 3, top + 2);
        inner.lineTo(cx + 15, top + depth * 0.73f);
        inner.lineTo(cx, top + depth * 0.90f);
        inner.lineTo(cx - 15, top + depth * 0.73f);
        inner.close();
        p.setColor(gold);
        c.drawPath(inner, p);
        p.setColor(goldLight);
        c.drawRect(lx + 3, top + 2, lx + 5, top + 17, p);
        c.drawRect(rx - 5, top + 2, rx - 3, top + 17, p);
    }

    private void drawPixelLeaf(Canvas c, float startX, float startY, float endX, float endY,
                               float halfWidth, int detail) {
        Paint p = pixelPaint;
        float dx = endX - startX;
        float dy = endY - startY;
        float length = Math.max(1f, (float) Math.hypot(dx, dy));
        float nx = -dy / length * halfWidth;
        float ny = dx / length * halfWidth;

        int[] outer = leafPolygon(startX, startY, dx, dy, nx, ny, 1f);
        polygon(c, p, leafOutline, outer);
        int[] body = leafPolygon(startX, startY, dx, dy, nx, ny, 0.78f);
        polygon(c, p, leafDark, body);
        int[] lightSide = leafSidePolygon(startX, startY, dx, dy, nx, ny, 0.0f, 0.48f, 0.52f);
        polygon(c, p, leafMid, lightSide);
        int[] highlight = leafSidePolygon(startX, startY, dx, dy, nx, ny, 0.10f, 0.36f, 0.32f);
        polygon(c, p, leafLight, highlight);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.SQUARE);
        p.setStrokeWidth(1f);
        p.setColor(leafVein);
        Path spine = new Path();
        spine.moveTo(Math.round(startX), Math.round(startY));
        spine.lineTo(Math.round(endX), Math.round(endY));
        c.drawPath(spine, p);
        p.setStrokeWidth(1f);
        for (int i = 1; i <= (detail >= 2 ? 5 : 3); i++) {
            float t = i / (detail >= 2 ? 6f : 4f);
            float vx = startX + dx * t;
            float vy = startY + dy * t;
            float side = (i % 2 == 0) ? 1f : -1f;
            p.setColor(i % 2 == 0 ? leafLight : leafDark);
            Path vein = new Path();
            vein.moveTo(Math.round(vx), Math.round(vy));
            vein.lineTo(Math.round(vx + nx * 0.68f * side), Math.round(vy + ny * 0.68f * side));
            c.drawPath(vein, p);
            vein.reset();
            vein.moveTo(Math.round(vx), Math.round(vy));
            vein.lineTo(Math.round(vx - nx * 0.46f * side), Math.round(vy - ny * 0.46f * side));
            c.drawPath(vein, p);
        }
        p.setStyle(Paint.Style.FILL);
        // Uneven highlight/shadow clusters break the leaf into natural pixel planes.
        for (int i = 0; i < 5; i++) {
            float t = 0.19f + i * 0.135f;
            int vx = Math.round(startX + dx * t);
            int vy = Math.round(startY + dy * t);
            int hx = Math.round(vx + nx * 0.30f);
            int hy = Math.round(vy + ny * 0.30f);
            p.setColor((i % 2 == 0) ? leafHighlight : leafLight);
            c.drawRect(hx, hy, hx + 2 + (i % 2), hy + 1, p);
            int sx = Math.round(vx - nx * 0.28f);
            int sy = Math.round(vy - ny * 0.28f);
            p.setColor(leafDark);
            c.drawRect(sx, sy, sx + 2, sy + 2, p);
        }
        int midX = Math.round((startX + endX) * 0.5f);
        int midY = Math.round((startY + endY) * 0.5f);
        p.setColor(leafHighlight);
        c.drawRect(midX - 3, midY - 2, midX + 1, midY, p);
        p.setColor(leafDark);
        c.drawRect(midX + 2, midY + 3, midX + 5, midY + 5, p);
    }

    private int[] leafPolygon(float sx, float sy, float dx, float dy,
                              float nx, float ny, float factor) {
        return new int[]{
                Math.round(sx), Math.round(sy),
                Math.round(sx + dx * 0.20f + nx * 0.50f * factor), Math.round(sy + dy * 0.20f + ny * 0.50f * factor),
                Math.round(sx + dx * 0.48f + nx * factor), Math.round(sy + dy * 0.48f + ny * factor),
                Math.round(sx + dx * 0.76f + nx * 0.55f * factor), Math.round(sy + dy * 0.76f + ny * 0.55f * factor),
                Math.round(sx + dx), Math.round(sy + dy),
                Math.round(sx + dx * 0.78f - nx * 0.50f * factor), Math.round(sy + dy * 0.78f - ny * 0.50f * factor),
                Math.round(sx + dx * 0.45f - nx * 0.70f * factor), Math.round(sy + dy * 0.45f - ny * 0.70f * factor),
                Math.round(sx + dx * 0.17f - nx * 0.36f * factor), Math.round(sy + dy * 0.17f - ny * 0.36f * factor)
        };
    }

    private int[] leafSidePolygon(float sx, float sy, float dx, float dy,
                                  float nx, float ny, float t0, float t1, float widthFactor) {
        return new int[]{
                Math.round(sx + dx * t0), Math.round(sy + dy * t0),
                Math.round(sx + dx * (t0 + 0.16f) + nx * widthFactor), Math.round(sy + dy * (t0 + 0.16f) + ny * widthFactor),
                Math.round(sx + dx * t1 + nx * widthFactor * 0.65f), Math.round(sy + dy * t1 + ny * widthFactor * 0.65f),
                Math.round(sx + dx * (t1 + 0.10f)), Math.round(sy + dy * (t1 + 0.10f)),
                Math.round(sx + dx * (t1 - 0.05f) - nx * widthFactor * 0.30f), Math.round(sy + dy * (t1 - 0.05f) - ny * widthFactor * 0.30f),
                Math.round(sx + dx * (t0 + 0.12f) - nx * widthFactor * 0.40f), Math.round(sy + dy * (t0 + 0.12f) - ny * widthFactor * 0.40f)
        };
    }

    private void drawPixelCluster(Canvas c, int x, int y, int color) {
        Paint p = pixelPaint;
        p.setColor(color);
        c.drawRect(x, y, x + 4, y + 2, p);
        c.drawRect(x + 2, y - 2, x + 5, y, p);
        c.drawRect(x + 4, y + 2, x + 6, y + 4, p);
    }

    private void polygon(Canvas c, Paint p, int color, int... xy) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        Path shape = new Path();
        shape.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) shape.lineTo(xy[i], xy[i + 1]);
        shape.close();
        c.drawPath(shape, p);
    }

    private Paint paintWith(int color) {
        pixelPaint.setColor(color);
        pixelPaint.setStyle(Paint.Style.FILL);
        return pixelPaint;
    }

    private float getPlantScale(float width, float height) {
        float fitWidth = (width * 0.90f) / PLANT_W;
        float fitHeight = (height * 0.66f) / PLANT_H;
        float growth = planted ? (0.48f + 0.52f * (float) Math.sqrt(progress / 100f)) : 0f;
        return Math.min(fitWidth, fitHeight) * growth;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0f || h <= 0f) return;

        // For the growing/mature stages, show the exact JX2 screenshot crop.
        // This is a composite scene (tree + its original ground), so do not
        // independently recolor or warp the background along with the tree.
        if (planted && stage >= 4 && jx2ReferenceScene != null) {
            canvas.drawColor(referenceGrassColor);
            float sceneHeight = w * jx2ReferenceScene.getHeight()
                    / (float) jx2ReferenceScene.getWidth();
            float sceneTop = (h - sceneHeight) * 0.5f;
            rect.set(0f, sceneTop, w, sceneTop + sceneHeight);
            canvas.drawBitmap(jx2ReferenceScene, null, rect, referenceScenePaint);

            // Small local response only. No theme-colored full-screen flash or scrim.
            if (tapAnimationStart > 0L) {
                float elapsed = (SystemClock.uptimeMillis() - tapAnimationStart) / 520f;
                if (elapsed < 1f) {
                    drawTapRipple(canvas, lastTapX, lastTapY, elapsed);
                    postInvalidateOnAnimation();
                } else {
                    tapAnimationStart = 0L;
                }
            }
            return;
        }

        rect.set(0f, 0f, w, h);
        if (fieldBitmap != null) {
            canvas.drawBitmap(fieldBitmap, null, rect, bitmapPaint);
        }

        float centerX = w * 0.5f;
        float groundY = h * 0.845f;
        if (plantBitmap != null) {
            float scale = getPlantScale(w, h);
            long now = SystemClock.uptimeMillis();
            float wind = (float) Math.sin((now - animationStart) / 1800.0) * dp(1.0f);
            float tap = 0f;
            float elapsed = 1f;
            if (tapAnimationStart > 0L) {
                elapsed = (now - tapAnimationStart) / 780f;
                if (elapsed < 1f) {
                    // Early-stage plant flexes while its lower root area stays anchored.
                    tap = tapDirection * dp(18f) * (float) Math.exp(-4.0f * elapsed)
                            * (float) Math.sin(elapsed * Math.PI * 2.25f);
                } else {
                    tapAnimationStart = 0L;
                }
            }
            drawBentPlant(canvas, centerX, groundY, scale, wind + tap);
            if (tapAnimationStart > 0L) {
                drawTapRipple(canvas, lastTapX, lastTapY, Math.min(1f, elapsed));
                postInvalidateOnAnimation();
            }
        } else {
            drawPixelSeed(canvas, centerX, groundY, w);
        }
    }

    private void drawBentPlant(Canvas canvas, float centerX, float groundY,
                               float scale, float bendAmount) {
        for (int row = 0; row <= MESH_Y; row++) {
            float srcY = PLANT_H * row / (float) MESH_Y;
            float flex = clamp01((FLEX_START_Y - srcY) / FLEX_START_Y);
            flex = flex * flex * (3f - 2f * flex);
            float displacement = bendAmount * flex * 0.95f;
            float dstY = groundY + (srcY - ROOT_LINE_Y) * scale;
            for (int col = 0; col <= MESH_X; col++) {
                float srcX = PLANT_W * col / (float) MESH_X;
                int index = (row * (MESH_X + 1) + col) * 2;
                meshVertices[index] = centerX + (srcX - PLANT_W * 0.5f) * scale + displacement;
                meshVertices[index + 1] = dstY;
            }
        }
        bitmapPaint.setAntiAlias(false);
        bitmapPaint.setFilterBitmap(false);
        canvas.drawBitmapMesh(plantBitmap, MESH_X, MESH_Y,
                meshVertices, 0, null, 0, bitmapPaint);
    }

    private void drawPixelSeed(Canvas canvas, float centerX, float groundY, float width) {
        float scale = Math.min(width * 0.06f, dp(18f));
        Paint p = bitmapPaint;
        p.setColor(soilDark);
        canvas.drawOval(centerX - scale, groundY - scale * 0.15f,
                centerX + scale, groundY + scale * 0.34f, p);
        p.setColor(goldDark);
        canvas.drawOval(centerX - scale * 0.32f, groundY - scale * 0.55f,
                centerX + scale * 0.32f, groundY + scale * 0.24f, p);
        p.setColor(goldLight);
        canvas.drawRect(centerX - scale * 0.12f, groundY - scale * 0.43f,
                centerX + scale * 0.05f, groundY - scale * 0.05f, p);
    }

    private void drawTapRipple(Canvas canvas, float x, float y, float elapsed) {
        Paint p = bitmapPaint;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(1f));
        p.setColor(alpha(goldLight, (int) (72f * (1f - elapsed))));
        float radius = dp(3f + elapsed * 13f);
        canvas.drawCircle(x, y, radius, p);
        p.setStyle(Paint.Style.FILL);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
