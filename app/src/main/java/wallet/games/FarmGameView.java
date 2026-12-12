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
        drawBoardShadow(canvas);
        for (int row = 0; row < ROWS; row++) {
            for (int column = 0; column < COLUMNS; column++) {
                float left = boardLeft + column * cellSize;
                float top = boardTop + row * cellSize;
                drawPlot(canvas, plots[row][column], left, top, cellSize);
            }
        }
    }

    private void drawMeadow(Canvas canvas, float width, float height) {
        paint.setShader(new LinearGradient(0f, 0f, 0f, height,
                Color.rgb(195, 224, 148), Color.rgb(117, 173, 92), Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRect(0f, 0f, width, height, paint);
        paint.setShader(null);
        for (int i = 0; i < 70; i++) {
            float x = ((i * 73f) % Math.max(1f, width - dp(8f))) + dp(4f);
            float y = ((i * 47f) % Math.max(1f, height - dp(8f))) + dp(4f);
            float size = dp(3f + (i % 4));
            paint.setColor(i % 3 == 0 ? 0x507eaa48 : 0x4074a34a);
            paint.setStrokeWidth(dp(1.2f));
            canvas.drawLine(x, y + size, x - size * .35f, y - size, paint);
            canvas.drawLine(x, y + size, x + size * .55f, y - size * .55f, paint);
        }
        paint.setColor(0x287b9b42);
        rect.set(width * .04f, height * .08f, width * .96f, height * .92f);
        canvas.drawRoundRect(rect, dp(22f), dp(22f), paint);
    }

    private void drawBoardShadow(Canvas canvas) {
        rect.set(boardLeft - dp(5f), boardTop - dp(5f),
                boardLeft + boardWidth + dp(5f), boardTop + boardHeight + dp(5f));
        paint.setColor(0x303c6d31);
        canvas.drawRoundRect(rect, dp(22f), dp(22f), paint);
    }

    private void drawPlot(Canvas canvas, Plot plot, float left, float top, float size) {
        float inset = size * .095f;
        rect.set(left + inset, top + size * .13f, left + size - inset, top + size * .88f);
        paint.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                plot.state == 0 ? new int[]{0xffd6b17b, 0xffa9774d}
                        : new int[]{0xffa8794f, 0xff805338}, null, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawOval(rect, paint);
        paint.setShader(null);
        paint.setColor(0x40734b31);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        canvas.drawOval(rect, paint);
        paint.setStyle(Paint.Style.FILL);
        if (plot.state != 0) {
            float moistureHeight = rect.height() * .2f * plot.moisture;
            if (moistureHeight > dp(1f)) {
                rect.set(left + size * .26f, top + size * .72f - moistureHeight,
                        left + size * .74f, top + size * .72f);
                paint.setColor(0x8f5bb8cf);
                canvas.drawOval(rect, paint);
            }
            drawCrop(canvas, plot, left + size * .5f, top + size * .57f, size);
        } else {
            paint.setColor(0x40845135);
            canvas.drawCircle(left + size * .5f, top + size * .52f, size * .035f, paint);
            paint.setColor(0x30845135);
            canvas.drawCircle(left + size * .39f, top + size * .6f, size * .022f, paint);
            canvas.drawCircle(left + size * .62f, top + size * .6f, size * .022f, paint);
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
        float unit = size;
        paint.setColor(0x573d612b);
        canvas.drawOval(-unit * .19f, -unit * .025f, unit * .19f, unit * .045f, paint);
        drawStem(canvas, 0f, 0f, sway * .4f, -unit * .4f, 0xff4b8c43, unit * .035f);
        drawLeaf(canvas, -unit * .01f, -unit * .19f, -unit * .28f, -unit * .34f, 0xff61a94e);
        drawLeaf(canvas, unit * .01f, -unit * .27f, unit * .27f, -unit * .42f, 0xff7ab94e);
        drawLeaf(canvas, 0f, -unit * .11f, -unit * .23f, -unit * .17f, 0xff4e973f);
        drawGrainHead(canvas, sway * .55f, -unit * .53f, unit * .07f, 0xffe5bd55);
    }

    private void drawRice(Canvas canvas, float size, float sway) {
        float unit = size;
        paint.setColor(0x573d612b);
        canvas.drawOval(-unit * .2f, -unit * .025f, unit * .2f, unit * .045f, paint);
        drawStem(canvas, 0f, 0f, -sway * .25f, -unit * .34f, 0xff4b8744, unit * .03f);
        drawStem(canvas, -unit * .04f, -unit * .02f, -sway, -unit * .42f, 0xff538f45, unit * .024f);
        drawStem(canvas, unit * .04f, -unit * .02f, sway, -unit * .4f, 0xff5a9948, unit * .024f);
        drawLeaf(canvas, -unit * .02f, -unit * .12f, -unit * .3f, -unit * .28f, 0xff67a84a);
        drawLeaf(canvas, unit * .02f, -unit * .16f, unit * .29f, -unit * .31f, 0xff7ab451);
        drawGrainHead(canvas, -sway, -unit * .49f, unit * .055f, 0xffd7c06b);
        drawGrainHead(canvas, sway, -unit * .46f, unit * .05f, 0xffe4cb79);
    }

    private void drawBanana(Canvas canvas, float size, float sway) {
        float unit = size;
        paint.setColor(0x573d612b);
        canvas.drawOval(-unit * .2f, -unit * .025f, unit * .2f, unit * .045f, paint);
        drawStem(canvas, 0f, 0f, sway * .45f, -unit * .32f, 0xff4f8643, unit * .05f);
        drawLeaf(canvas, 0f, -unit * .26f, -unit * .31f, -unit * .43f, 0xff4e9846);
        drawLeaf(canvas, 0f, -unit * .29f, unit * .34f, -unit * .42f, 0xff77b653);
        drawLeaf(canvas, 0f, -unit * .29f, -unit * .14f, -unit * .54f, 0xff5da84c);
        drawLeaf(canvas, 0f, -unit * .28f, unit * .16f, -unit * .53f, 0xff3f873e);
        paint.setShader(new LinearGradient(-unit * .04f, -unit * .42f, unit * .1f, -unit * .21f,
                0xffffe98a, 0xffd5a72e, Shader.TileMode.CLAMP));
        for (int i = 0; i < 4; i++) {
            float x = (i - 1.5f) * unit * .045f;
            rect.set(x - unit * .045f, -unit * (.42f - Math.abs(i - 1.5f) * .018f),
                    x + unit * .045f, -unit * .23f);
            canvas.drawRoundRect(rect, unit * .05f, unit * .05f, paint);
        }
        paint.setShader(null);
        paint.setColor(0xff80612d);
        canvas.drawCircle(0f, -unit * .42f, unit * .025f, paint);
    }

    private void drawStem(Canvas canvas, float x1, float y1, float x2, float y2, int color, float width) {
        paint.setColor(color);
        paint.setStrokeWidth(width);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(x1, y1, x2, y2, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xffa8d77b);
        canvas.drawLine(x1 - width * .18f, y1, x2 - width * .18f, y2, paint);
    }

    private void drawLeaf(Canvas canvas, float baseX, float baseY, float tipX, float tipY, int color) {
        float midX = (baseX + tipX) * .5f;
        float midY = (baseY + tipY) * .5f;
        path.reset();
        path.moveTo(baseX, baseY);
        path.quadTo(midX - (tipY - baseY) * .22f, midY - (tipX - baseX) * .08f,
                tipX, tipY);
        path.quadTo(midX + (tipY - baseY) * .16f, midY + (tipX - baseX) * .06f,
                baseX, baseY);
        paint.setShader(new LinearGradient(baseX, tipY, tipX, baseY,
                lighten(color, .42f), color, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawPath(path, paint);
        paint.setShader(null);
        paint.setColor(0xff347a3a);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, dp(.7f)));
        canvas.drawPath(path, paint);
        paint.setColor(0xffd0e28c);
        paint.setStrokeWidth(Math.max(1f, dp(.65f)));
        canvas.drawLine(baseX, baseY, tipX, tipY, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawGrainHead(Canvas canvas, float x, float y, float radius, int color) {
        paint.setColor(0xff4a813b);
        paint.setStrokeWidth(radius * .5f);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(x, y + radius * 1.5f, x, y - radius * 2.2f, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 5; i++) {
            float offset = (i - 2) * radius * .72f;
            rect.set(x - radius * .55f + Math.abs(offset) * .25f,
                    y + offset - radius * .7f,
                    x + radius * .55f + Math.abs(offset) * .25f,
                    y + offset + radius * .7f);
            paint.setColor(i % 2 == 0 ? color : lighten(color, .18f));
            canvas.drawOval(rect, paint);
        }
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

    private static int lighten(int color, float amount) {
        int red = Color.red(color);
        int green = Color.green(color);
        int blue = Color.blue(color);
        return Color.rgb((int) (red + (255 - red) * amount),
                (int) (green + (255 - green) * amount),
                (int) (blue + (255 - blue) * amount));
    }
}
