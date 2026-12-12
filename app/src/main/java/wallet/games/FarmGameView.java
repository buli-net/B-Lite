package wallet.games;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Random;

/** Lightweight vector farm game. Crop artwork is drawn directly with Canvas paths. */
public final class FarmGameView extends View {
    public interface Listener {
        void onFarmStateChanged(String weather, int wheat, int rice, int banana);
    }

    private static final int ROWS = 6;
    private static final int COLUMNS = 6;
    private static final long WEATHER_INTERVAL_MS = 5_000L;
    private static final long WATER_DURATION_MS = 20_000L;
    private static final String SAVE_VERSION = "1";

    public static final int ACTION_WHEAT = 0;
    public static final int ACTION_RICE = 1;
    public static final int ACTION_BANANA = 2;
    public static final int ACTION_WATER = 3;
    public static final int ACTION_HARVEST = 4;

    private static final class Plot {
        int state;
        int crop;
        long plantedAt;
        float moisture;
    }

    private final Plot[][] plots = new Plot[ROWS][COLUMNS];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private final Random random = new Random();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!updatesEnabled) return;
            advance(System.currentTimeMillis());
            invalidate();
            handler.postDelayed(this, 180L);
        }
    };

    private Listener listener;
    private int selectedAction = ACTION_WHEAT;
    private int harvestedWheat;
    private int harvestedRice;
    private int harvestedBanana;
    private boolean raining;
    private long lastUpdate = System.currentTimeMillis();
    private long lastWeatherCheck = lastUpdate;
    private boolean updatesEnabled;
    private float boardLeft;
    private float boardTop;
    private float cellSize;
    private float boardWidth;
    private float boardHeight;

    public FarmGameView(Context context) {
        super(context);
        initialize();
    }

    public FarmGameView(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public FarmGameView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    private void initialize() {
        setFocusable(true);
        for (int row = 0; row < ROWS; row++) {
            for (int column = 0; column < COLUMNS; column++) {
                plots[row][column] = new Plot();
            }
        }
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
        notifyStateChanged();
    }

    public void setSelectedAction(int action) {
        if (action < ACTION_WHEAT || action > ACTION_HARVEST) return;
        selectedAction = action;
        invalidate();
    }

    public int getSelectedAction() {
        return selectedAction;
    }

    public int getHarvestedWheat() { return harvestedWheat; }
    public int getHarvestedRice() { return harvestedRice; }
    public int getHarvestedBanana() { return harvestedBanana; }
    public String getWeather() { return raining ? "rain" : "sunny"; }

    public void startUpdates() {
        if (updatesEnabled) return;
        updatesEnabled = true;
        lastUpdate = System.currentTimeMillis();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    public void stopUpdates() {
        updatesEnabled = false;
        handler.removeCallbacks(ticker);
    }

    public String saveState() {
        JSONObject root = new JSONObject();
        JSONArray entries = new JSONArray();
        try {
            root.put("version", SAVE_VERSION);
            root.put("wheat", harvestedWheat);
            root.put("rice", harvestedRice);
            root.put("banana", harvestedBanana);
            root.put("weather", raining ? "rain" : "sunny");
            root.put("lastWeatherCheck", lastWeatherCheck);
            root.put("savedAt", System.currentTimeMillis());
            for (int row = 0; row < ROWS; row++) {
                for (int column = 0; column < COLUMNS; column++) {
                    Plot plot = plots[row][column];
                    JSONObject item = new JSONObject();
                    item.put("state", plot.state);
                    item.put("crop", plot.crop);
                    item.put("plantedAt", plot.plantedAt);
                    item.put("moisture", plot.moisture);
                    entries.put(item);
                }
            }
            root.put("plots", entries);
        } catch (JSONException ignored) {
            return "{}";
        }
        return root.toString();
    }

    public void restoreState(String encoded) {
        if (encoded == null || encoded.isEmpty()) return;
        try {
            JSONObject root = new JSONObject(encoded);
            if (!SAVE_VERSION.equals(root.optString("version"))) return;
            harvestedWheat = Math.max(0, root.optInt("wheat", 0));
            harvestedRice = Math.max(0, root.optInt("rice", 0));
            harvestedBanana = Math.max(0, root.optInt("banana", 0));
            raining = "rain".equals(root.optString("weather"));
            lastWeatherCheck = root.optLong("lastWeatherCheck", System.currentTimeMillis());
            JSONArray entries = root.optJSONArray("plots");
            if (entries != null && entries.length() == ROWS * COLUMNS) {
                int index = 0;
                for (int row = 0; row < ROWS; row++) {
                    for (int column = 0; column < COLUMNS; column++) {
                        JSONObject item = entries.optJSONObject(index++);
                        if (item == null) continue;
                        Plot plot = plots[row][column];
                        plot.state = clamp(item.optInt("state", 0), 0, 2);
                        plot.crop = clamp(item.optInt("crop", 0), 0, 2);
                        plot.plantedAt = Math.max(0L, item.optLong("plantedAt", 0L));
                        plot.moisture = clamp(item.optDouble("moisture", 0d) > 1d
                                ? 1f : (float) item.optDouble("moisture", 0d), 0f, 1f);
                    }
                }
            }
            lastUpdate = System.currentTimeMillis();
            advance(lastUpdate);
            notifyStateChanged();
            invalidate();
        } catch (JSONException | RuntimeException ignored) {
            // Invalid or old save data is ignored without affecting the rest of the app.
        }
    }

    private void advance(long now) {
        long delta = Math.max(0L, Math.min(now - lastUpdate, 86_400_000L));
        lastUpdate = now;
        float waterLoss = delta / (float) WATER_DURATION_MS;
        boolean changed = false;
        for (int row = 0; row < ROWS; row++) {
            for (int column = 0; column < COLUMNS; column++) {
                Plot plot = plots[row][column];
                if (plot.state == 0) continue;
                float oldMoisture = plot.moisture;
                plot.moisture = Math.max(0f, plot.moisture - waterLoss);
                if (plot.state == 1 && plot.moisture > 0f
                        && now - plot.plantedAt >= growthTime(plot.crop)) {
                    plot.state = 2;
                    changed = true;
                }
                if (Math.abs(oldMoisture - plot.moisture) > .02f) changed = true;
            }
        }
        if (now - lastWeatherCheck >= WEATHER_INTERVAL_MS) {
            lastWeatherCheck = now;
            raining = random.nextFloat() < .2f;
            if (raining) {
                for (int row = 0; row < ROWS; row++) {
                    for (int column = 0; column < COLUMNS; column++) {
                        Plot plot = plots[row][column];
                        if (plot.state != 0) plot.moisture = Math.min(1f, plot.moisture + .5f);
                    }
                }
            }
            changed = true;
        }
        if (changed) notifyStateChanged();
    }

    private static long growthTime(int crop) {
        if (crop == ACTION_RICE) return 12_000L;
        if (crop == ACTION_BANANA) return 15_000L;
        return 10_000L;
    }

    private void notifyStateChanged() {
        if (listener != null) {
            listener.onFarmStateChanged(getWeather(), harvestedWheat, harvestedRice, harvestedBanana);
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startUpdates();
    }

    @Override protected void onDetachedFromWindow() {
        stopUpdates();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) return;
        drawMeadow(canvas, width, height);
        float sidePadding = dp(14f);
        float availableWidth = Math.max(1f, width - sidePadding * 2f);
        float availableHeight = Math.max(1f, height - dp(28f));
        cellSize = Math.min(availableWidth / COLUMNS, availableHeight / ROWS);
        boardWidth = cellSize * COLUMNS;
        boardHeight = cellSize * ROWS;
        boardLeft = (width - boardWidth) / 2f;
        boardTop = Math.max(dp(12f), (height - boardHeight) / 2f);
        for (int row = 0; row < ROWS; row++) {
            for (int column = 0; column < COLUMNS; column++) {
                float left = boardLeft + column * cellSize;
                float top = boardTop + row * cellSize;
                drawPlot(canvas, plots[row][column], left, top, cellSize);
            }
        }
    }

    private void drawMeadow(Canvas canvas, float width, float height) {
        paint.setShader(new LinearGradient(0f, 0f, width * .18f, height,
                new int[]{0xffa4c66c, 0xff88ae54, 0xff729849},
                new float[]{0f, .52f, 1f}, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRect(0f, 0f, width, height, paint);
        paint.setShader(null);

        // Subtle field furrows replace the former overlapping translucent panels.
        paint.setColor(0x1670923f);
        for (int i = 0; i < 5; i++) {
            float y = height * (.13f + i * .19f);
            rect.set(-width * .08f, y, width * 1.08f, y + dp(13f));
            canvas.drawOval(rect, paint);
        }
        // Deterministic grass strokes add texture without random flicker.
        for (int i = 0; i < 54; i++) {
            float x = dp(8f) + ((i * 79f + (i % 4) * 13f) % Math.max(1f, width - dp(16f)));
            float y = dp(8f) + ((i * 53f + (i % 7) * 11f) % Math.max(1f, height - dp(16f)));
            float h = dp(4f + (i % 4) * 1.8f);
            paint.setColor(i % 3 == 0 ? 0x80547831 : 0x70648b38);
            paint.setStrokeWidth(dp(1.1f));
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawLine(x, y, x - h * .35f, y - h, paint);
            canvas.drawLine(x, y, x + h * .18f, y - h * 1.25f, paint);
            canvas.drawLine(x, y, x + h * .72f, y - h * .78f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        // A narrow worn path sits behind the plots, not over them.
        paint.setColor(0x20765c36);
        rect.set(width * .08f, height * .035f, width * .92f, height * .105f);
        canvas.drawOval(rect, paint);
        paint.setColor(0x18775a32);
        rect.set(width * .12f, height * .045f, width * .88f, height * .092f);
        canvas.drawOval(rect, paint);
    }

    private void drawPlot(Canvas canvas, Plot plot, float left, float top, float size) {
        float cx = left + size * .5f;
        float cy = top + size * .53f;
        float rx = size * .405f;
        float ry = size * .355f;

        paint.setColor(0x33402d1e);
        canvas.drawOval(cx - rx * 1.04f, cy - ry * .78f + dp(2f),
                cx + rx * 1.04f, cy + ry * .9f + dp(2f), paint);

        rect.set(cx - rx, cy - ry, cx + rx, cy + ry);
        int topSoil = plot.state == 0 ? 0xffdfb77a : 0xffa36b43;
        int bottomSoil = plot.state == 0 ? 0xffb98450 : 0xff75472f;
        paint.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                topSoil, bottomSoil, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawOval(rect, paint);
        paint.setShader(null);

        paint.setColor(plot.state == 0 ? 0x557c5738 : 0x80533328);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        canvas.drawOval(rect, paint);
        paint.setColor(plot.state == 0 ? 0x3d704b2c : 0x4c3e2b20);
        paint.setStrokeWidth(dp(.8f));
        canvas.drawArc(cx - rx * .68f, cy - ry * .45f, cx + rx * .68f, cy + ry * .58f,
                18f, 144f, false, paint);
        canvas.drawArc(cx - rx * .58f, cy - ry * .32f, cx + rx * .58f, cy + ry * .68f,
                195f, 130f, false, paint);
        paint.setStyle(Paint.Style.FILL);

        paint.setColor(plot.state == 0 ? 0x50774d2e : 0x66462d21);
        canvas.drawCircle(cx - size * .13f, cy + size * .02f, size * .018f, paint);
        canvas.drawCircle(cx + size * .17f, cy - size * .11f, size * .014f, paint);
        canvas.drawCircle(cx + size * .05f, cy + size * .13f, size * .012f, paint);

        if (plot.state != 0) {
            if (plot.moisture > .06f) {
                paint.setColor(0x725f9eae);
                canvas.drawOval(cx - size * .19f, cy + size * .18f,
                        cx + size * .19f, cy + size * .235f, paint);
                paint.setColor(0x5a9bc4ce);
                canvas.drawOval(cx - size * .13f, cy + size * .18f,
                        cx + size * .02f, cy + size * .20f, paint);
            }
            drawCrop(canvas, plot, cx, cy + size * .22f, size);
        }
    }

    private void drawCrop(Canvas canvas, Plot plot, float centerX, float groundY, float size) {
        float progress = plot.state == 2 ? 1f
                : clamp((System.currentTimeMillis() - plot.plantedAt) / (float) growthTime(plot.crop), .12f, 1f);
        float scale = .25f + progress * .75f;
        if (plot.state == 1 && progress < .18f) {
            paint.setColor(plot.crop == ACTION_BANANA ? 0xffe3c64c : 0xff72522f);
            canvas.drawOval(centerX - size * .055f, groundY - size * .07f,
                    centerX + size * .055f, groundY + size * .015f, paint);
            return;
        }
        canvas.save();
        canvas.translate(centerX, groundY);
        canvas.scale(scale, scale);
        float sway = (float) Math.sin(System.currentTimeMillis() / 620d + centerX * .03d) * size * .018f;
        if (plot.crop == ACTION_WHEAT) drawWheat(canvas, size, sway);
        else if (plot.crop == ACTION_RICE) drawRice(canvas, size, sway);
        else drawBanana(canvas, size, sway);
        canvas.restore();
    }

    private void drawWheat(Canvas canvas, float size, float sway) {
        float u = size;
        drawGroundShadow(canvas, u);
        // Wheat: several upright stalks, each with a dense golden ear and awns.
        float[] bases = {-0.105f, -0.035f, 0.045f, 0.115f};
        float[] tops = {-0.47f, -0.59f, -0.55f, -0.43f};
        for (int i = 0; i < bases.length; i++) {
            float bx = bases[i] * u;
            float tx = bx + sway * (i % 2 == 0 ? .35f : -.3f);
            float ty = tops[i] * u;
            drawCurvedStem(canvas, bx, 0f, tx, ty, 0xff548b3d, u * .016f);
            if (i == 0 || i == 2) {
                drawBlade(canvas, bx, -u * .12f, bx - u * .22f, -u * .30f,
                        u * .042f, 0xff559443, 0xffa7c95b, true);
            } else {
                drawBlade(canvas, bx, -u * .16f, bx + u * .21f, -u * .34f,
                        u * .039f, 0xff4d873b, 0xffa3c657, true);
            }
            drawWheatEar(canvas, tx, ty, u * (i == 1 ? .073f : .061f), i == 1 ? 1f : .84f);
        }
        drawBlade(canvas, -u * .025f, -u * .10f, -u * .29f, -u * .23f,
                u * .046f, 0xff43813a, 0xff8bb94e, true);
        drawBlade(canvas, u * .01f, -u * .18f, u * .27f, -u * .27f,
                u * .043f, 0xff4a8b3c, 0xff9bc45a, true);
    }

    private void drawRice(Canvas canvas, float size, float sway) {
        float u = size;
        drawGroundShadow(canvas, u);
        // Rice: a dense tuft of fine leaves with loose, drooping grain panicles.
        float[] bx = {-0.15f, -0.085f, -0.015f, 0.065f, 0.14f};
        float[] tx = {-0.23f, -0.13f, 0.025f, 0.15f, 0.22f};
        float[] ty = {-0.43f, -0.55f, -0.51f, -0.57f, -0.44f};
        for (int i = 0; i < bx.length; i++) {
            float baseX = bx[i] * u;
            float topX = tx[i] * u + sway * (i % 2 == 0 ? .4f : -.35f);
            float topY = ty[i] * u;
            drawCurvedStem(canvas, baseX, 0f, topX, topY, 0xff4f8d43, u * .012f);
            float leafEndX = (i - 2) * u * .14f;
            drawBlade(canvas, baseX, -u * .10f, leafEndX, -u * (.27f + (i % 2) * .035f),
                    u * .032f, i % 2 == 0 ? 0xff4c8b3d : 0xff5b9b45,
                    0xffa8ca62, false);
            drawRicePanicle(canvas, topX, topY, u * (i == 2 ? .18f : .145f), i % 2 == 0);
        }
        drawBlade(canvas, -u * .04f, -u * .03f, -u * .25f, -u * .22f,
                u * .028f, 0xff4d873c, 0xff9bc45a, false);
        drawBlade(canvas, u * .03f, -u * .02f, u * .25f, -u * .24f,
                u * .028f, 0xff4b873b, 0xff9fc65b, false);
    }

    private void drawBanana(Canvas canvas, float size, float sway) {
        float u = size;
        drawGroundShadow(canvas, u);
        // Banana: thick pseudostem, broad paddle leaves and a hanging curved bunch.
        drawCurvedStem(canvas, 0f, 0f, sway * .35f, -u * .49f, 0xff397d3b, u * .052f);
        drawBlade(canvas, -u * .005f, -u * .29f, -u * .39f, -u * .48f,
                u * .105f, 0xff236f38, 0xff78b84b, true);
        drawBlade(canvas, u * .005f, -u * .34f, u * .40f, -u * .47f,
                u * .11f, 0xff246e37, 0xff82bf50, true);
        drawBlade(canvas, -u * .01f, -u * .39f, -u * .19f, -u * .63f,
                u * .085f, 0xff2a783b, 0xff8bc653, true);
        drawBlade(canvas, u * .015f, -u * .40f, u * .22f, -u * .65f,
                u * .085f, 0xff236d38, 0xff7fbd4b, true);
        drawBlade(canvas, 0f, -u * .43f, -u * .015f + sway * .1f, -u * .72f,
                u * .073f, 0xff2e803e, 0xffa0cf5e, true);
        float bunchX = u * .09f + sway * .18f;
        float bunchY = -u * .43f;
        drawBananaFruit(canvas, bunchX - u * .075f, bunchY + u * .005f, -1f, u);
        drawBananaFruit(canvas, bunchX - u * .035f, bunchY + u * .025f, -.35f, u);
        drawBananaFruit(canvas, bunchX + u * .012f, bunchY + u * .035f, .25f, u);
        drawBananaFruit(canvas, bunchX + u * .055f, bunchY + u * .005f, .8f, u);
        drawBananaFruit(canvas, bunchX - u * .012f, bunchY + u * .085f, .05f, u);
        paint.setColor(0xff5c6930);
        canvas.drawCircle(bunchX - u * .005f, bunchY - u * .015f, u * .022f, paint);
    }

    private void drawGroundShadow(Canvas canvas, float size) {
        paint.setColor(0x55402f20);
        canvas.drawOval(-size * .19f, -size * .014f, size * .19f, size * .045f, paint);
    }

    private void drawCurvedStem(Canvas canvas, float x1, float y1, float x2, float y2,
                                int color, float width) {
        path.reset();
        path.moveTo(x1, y1);
        path.cubicTo(x1 + (x2 - x1) * .08f, y1 + (y2 - y1) * .38f,
                x2 - (x2 - x1) * .16f, y1 + (y2 - y1) * .72f, x2, y2);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setColor(0xff285d32);
        canvas.drawPath(path, paint);
        paint.setStrokeWidth(width * .72f);
        paint.setColor(color);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    /** A pointed leaf with curved edges, center rib and side veins. */
    private void drawBlade(Canvas canvas, float baseX, float baseY, float tipX, float tipY,
                           float halfWidth, int darkColor, int lightColor, boolean broad) {
        float dx = tipX - baseX;
        float dy = tipY - baseY;
        float length = (float) Math.hypot(dx, dy);
        if (length < 1f) return;
        float nx = -dy / length;
        float ny = dx / length;
        float midX = (baseX + tipX) * .5f;
        float midY = (baseY + tipY) * .5f;
        Path leaf = new Path();
        leaf.moveTo(baseX, baseY);
        leaf.cubicTo(baseX + dx * .22f + nx * halfWidth * .7f,
                baseY + dy * .22f + ny * halfWidth * .7f,
                midX + nx * halfWidth, midY + ny * halfWidth, tipX, tipY);
        leaf.cubicTo(midX - nx * halfWidth * .72f, midY - ny * halfWidth * .72f,
                baseX + dx * .2f - nx * halfWidth * .45f,
                baseY + dy * .2f - ny * halfWidth * .45f, baseX, baseY);
        paint.setShader(new LinearGradient(baseX - nx * halfWidth, baseY - ny * halfWidth,
                baseX + nx * halfWidth, baseY + ny * halfWidth,
                lightColor, darkColor, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawPath(leaf, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(dp(.65f), halfWidth * .075f));
        paint.setColor(0xff285e32);
        canvas.drawPath(leaf, paint);
        Path rib = new Path();
        rib.moveTo(baseX, baseY);
        rib.cubicTo(baseX + dx * .32f + nx * halfWidth * .08f,
                baseY + dy * .32f + ny * halfWidth * .08f,
                baseX + dx * .72f, baseY + dy * .72f, tipX, tipY);
        paint.setStrokeWidth(Math.max(dp(.55f), halfWidth * .055f));
        paint.setColor(0xffd4e68a);
        canvas.drawPath(rib, paint);
        int veins = broad ? 5 : 3;
        for (int i = 1; i <= veins; i++) {
            float t = i / (float) (veins + 1);
            float vx = baseX + dx * t;
            float vy = baseY + dy * t;
            float reach = halfWidth * (1f - t) * .82f;
            paint.setStrokeWidth(Math.max(dp(.45f), halfWidth * .035f));
            paint.setColor(0x9d2c6b35);
            canvas.drawLine(vx, vy, vx + nx * reach, vy + ny * reach, paint);
            canvas.drawLine(vx, vy, vx - nx * reach * .82f, vy - ny * reach * .82f, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawWheatEar(Canvas canvas, float x, float y, float radius, float scale) {
        float r = radius * scale;
        paint.setColor(0xff8e642d);
        paint.setStrokeWidth(r * .38f);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(x, y + r * 2.6f, x, y - r * 3.2f, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 7; i++) {
            float t = (i - 3) * r * .72f;
            float spread = r * (.65f + (3 - Math.abs(i - 3)) * .1f);
            rect.set(x - spread, y + t - r * .72f, x - r * .04f, y + t + r * .68f);
            paint.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    0xffffeaa0, 0xffbc852e, Shader.TileMode.CLAMP));
            canvas.drawOval(rect, paint);
            rect.set(x + r * .04f, y + t - r * .68f, x + spread, y + t + r * .72f);
            paint.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    0xffffdf78, 0xffa96f27, Shader.TileMode.CLAMP));
            canvas.drawOval(rect, paint);
            paint.setShader(null);
            paint.setColor(0xffe9c66c);
            paint.setStrokeWidth(Math.max(dp(.45f), r * .075f));
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawLine(x - spread * .45f, y + t, x - spread * 1.05f, y + t - r * 1.05f, paint);
            canvas.drawLine(x + spread * .45f, y + t, x + spread * 1.05f, y + t - r * 1.05f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        paint.setColor(0xffe8c46a);
        paint.setStrokeWidth(r * .2f);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(x, y + r * 2.2f, x, y - r * 3.4f, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawRicePanicle(Canvas canvas, float x, float y, float length, boolean leanLeft) {
        float direction = leanLeft ? -1f : 1f;
        float endX = x + direction * length * .52f;
        float endY = y + length * .58f;
        Path branch = new Path();
        branch.moveTo(x, y);
        branch.cubicTo(x + direction * length * .18f, y + length * .10f,
                endX - direction * length * .12f, endY - length * .05f, endX, endY);
        paint.setColor(0xff73964c);
        paint.setStrokeWidth(Math.max(dp(.7f), length * .055f));
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawPath(branch, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 6; i++) {
            float t = (i + 1) / 7f;
            float gx = x + (endX - x) * t;
            float gy = y + (endY - y) * t + length * .055f;
            float offset = length * (.12f + (i % 2) * .035f);
            rect.set(gx - offset * .34f, gy - offset * .72f,
                    gx + offset * .34f, gy + offset * .72f);
            paint.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                    0xffffe5a0, 0xffb78d42, Shader.TileMode.CLAMP));
            canvas.drawOval(rect, paint);
            paint.setShader(null);
            paint.setColor(0xff9b7439);
            paint.setStrokeWidth(Math.max(dp(.4f), length * .018f));
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawOval(rect, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void drawBananaFruit(Canvas canvas, float x, float y, float lean, float unit) {
        float w = unit * .045f;
        float h = unit * .19f;
        Path fruit = new Path();
        fruit.moveTo(x - w * .45f, y - h * .48f);
        fruit.cubicTo(x + lean * w * .4f - w * 1.5f, y - h * .12f,
                x + lean * w * .8f - w * 1.35f, y + h * .28f,
                x + lean * w * .35f, y + h * .46f);
        fruit.cubicTo(x + w * .7f, y + h * .56f,
                x + w * 1.45f, y + h * .18f, x + w * .48f, y - h * .43f);
        fruit.close();
        paint.setShader(new LinearGradient(x - w, y - h * .4f, x + w, y + h * .45f,
                new int[]{0xfffff39a, 0xffffd64e, 0xffc98a25}, null, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawPath(fruit, paint);
        paint.setShader(null);
        paint.setColor(0xff8d6a25);
        paint.setStrokeWidth(Math.max(dp(.55f), w * .12f));
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawPath(fruit, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff5e7131);
        canvas.drawCircle(x - w * .42f, y - h * .47f, w * .22f, paint);
        paint.setColor(0x99fff4b4);
        paint.setStrokeWidth(Math.max(dp(.5f), w * .1f));
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(x - w * .38f, y - h * .28f, x - w * .12f, y + h * .18f, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            float x = event.getX();
            float y = event.getY();
            if (cellSize > 0f && x >= boardLeft && x < boardLeft + boardWidth
                    && y >= boardTop && y < boardTop + boardHeight) {
                int column = (int) ((x - boardLeft) / cellSize);
                int row = (int) ((y - boardTop) / cellSize);
                if (row >= 0 && row < ROWS && column >= 0 && column < COLUMNS) {
                    performAction(plots[row][column]);
                    invalidate();
                    return true;
                }
            }
        }
        return true;
    }

    private void performAction(Plot plot) {
        long now = System.currentTimeMillis();
        if (selectedAction <= ACTION_BANANA) {
            if (plot.state == 0) {
                plot.state = 1;
                plot.crop = selectedAction;
                plot.plantedAt = now;
                plot.moisture = 1f;
            }
        } else if (selectedAction == ACTION_WATER) {
            if (plot.state != 0) plot.moisture = 1f;
        } else if (selectedAction == ACTION_HARVEST) {
            if (plot.state == 2) {
                if (plot.crop == ACTION_WHEAT) harvestedWheat++;
                else if (plot.crop == ACTION_RICE) harvestedRice++;
                else harvestedBanana++;
                plot.state = 0;
                plot.crop = ACTION_WHEAT;
                plot.plantedAt = 0L;
                plot.moisture = 0f;
            }
        }
        advance(now);
        notifyStateChanged();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }


}
