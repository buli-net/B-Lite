package wallet.games;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

import java.util.Random;

/** Shared lifecycle, theme-aware board rendering and controls for independent games. */
public abstract class ArcadeGameView extends View {
    public static final String GAME_TETRIS = "tetris";
    public static final String GAME_RACING = "racing";
    public static final String GAME_TANK = "tank";
    public static final String GAME_SNAKE = "snake";

    public interface Listener {
        void onScoreChanged(int score, int level);
        void onGameOver(int score);
    }

    public static boolean isSupported(String key) {
        return GAME_TETRIS.equals(key) || GAME_RACING.equals(key)
                || GAME_TANK.equals(key) || GAME_SNAKE.equals(key);
    }

    protected final Paint paint = new Paint();
    protected final Random random = new Random();
    protected int columns;
    protected int rows;
    protected int score;
    protected int level = 1;
    protected int ticks;
    protected int colorBackground;
    protected int colorPrimary;
    protected int colorSecondary;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Listener listener;
    private boolean running;
    private boolean gameOver;
    private boolean initialized;
    private float downX;
    private float downY;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!running || gameOver) return;
            ticks++;
            onGameTick();
            invalidate();
            if (running && !gameOver) handler.postDelayed(this, getTickDelay());
        }
    };

    public ArcadeGameView(Context context) {
        super(context);
        initializeView();
    }

    private void initializeView() {
        setFocusable(true);
        resolveThemeColors();
    }

    public final void configure(Listener callback, Bundle savedState) {
        listener = callback;
        resolveThemeColors();
        if (savedState == null) {
            restartGame();
            return;
        }
        columns = savedState.getInt("columns", 0);
        rows = savedState.getInt("rows", 0);
        score = savedState.getInt("score", 0);
        level = savedState.getInt("level", 1);
        ticks = savedState.getInt("ticks", 0);
        gameOver = savedState.getBoolean("gameOver", false);
        running = false;
        initialized = true;
        onBoostChanged(false);
        onRestoreGameState(savedState);
        if (listener != null) {
            listener.onScoreChanged(score, level);
            if (gameOver) listener.onGameOver(score);
        }
        invalidate();
    }

    public final boolean hasActiveGame() {
        return initialized && !gameOver;
    }

    public final void saveGameState(Bundle outState) {
        if (outState == null || !initialized) return;
        outState.putInt("columns", columns);
        outState.putInt("rows", rows);
        outState.putInt("score", score);
        outState.putInt("level", level);
        outState.putInt("ticks", ticks);
        outState.putBoolean("gameOver", gameOver);
        onSaveGameState(outState);
    }

    protected void onSaveGameState(Bundle outState) { }
    protected void onRestoreGameState(Bundle savedState) { }

    public final void restartGame() {
        handler.removeCallbacks(ticker);
        score = 0;
        level = 1;
        ticks = 0;
        gameOver = false;
        running = true;
        onInitializeGame();
        initialized = true;
        if (listener != null) listener.onScoreChanged(score, level);
        invalidate();
        if (running && !gameOver) handler.postDelayed(ticker, getTickDelay());
    }

    public final void pauseGame() {
        running = false;
        onBoostChanged(false);
        handler.removeCallbacks(ticker);
    }

    public final void resumeGame() {
        if (!initialized || gameOver || running) return;
        running = true;
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, getTickDelay());
    }

    public final void moveLeft() {
        performControl(this::onMoveLeft);
    }
    public final void moveRight() {
        performControl(this::onMoveRight);
    }
    public final void moveUp() {
        performControl(this::onMoveUp);
    }
    public final void moveDown() {
        performControl(this::onMoveDown);
    }
    public final void action() {
        performControl(this::onAction);
    }

    public final void setBoost(boolean enabled) {
        if (!running || gameOver) enabled = false;
        onBoostChanged(enabled);
        rescheduleForSpeedChange();
        if (listener != null) listener.onScoreChanged(score, level);
    }

    public final int getSpeedIndicator() {
        long step = Math.max(1, getSpeedStepMillis());
        long fasterBy = getInitialTickDelay() - getTickDelay();
        return (int) Math.max(0, Math.min(9, fasterBy / step));
    }

    protected final void performControl(Runnable control) {
        if (!running || gameOver) return;
        control.run();
        invalidate();
        updateLevelAndNotify();
    }

    private void rescheduleForSpeedChange() {
        if (running && !gameOver) {
            handler.removeCallbacks(ticker);
            handler.postDelayed(ticker, getTickDelay());
        }
    }

    protected final void addScore(int amount) {
        if (amount == 0) return;
        score = Math.max(0, score + amount);
        updateLevelAndNotify();
    }

    protected final void updateLevelAndNotify() {
        level = Math.min(20, 1 + Math.max(0, score) / getPointsPerLevel());
        if (listener != null) listener.onScoreChanged(score, level);
    }

    protected final void endGame() {
        if (gameOver) return;
        gameOver = true;
        running = false;
        onBoostChanged(false);
        handler.removeCallbacks(ticker);
        if (listener != null) listener.onGameOver(score);
        invalidate();
    }

    protected final boolean isRunning() {
        return running && !gameOver;
    }
    protected final void refreshBoard() {
        invalidate();
    }

    protected abstract void onInitializeGame();
    protected abstract void onGameTick();
    protected abstract long getTickDelay();
    protected abstract long getInitialTickDelay();
    protected abstract long getSpeedStepMillis();
    protected abstract int getPointsPerLevel();
    protected abstract void onMoveLeft();
    protected abstract void onMoveRight();
    protected abstract void onMoveUp();
    protected abstract void onMoveDown();
    protected abstract void onAction();
    protected void onBoostChanged(boolean enabled) { }
    protected void onTap(float x, float width) { }
    protected abstract void onDrawGame(Canvas canvas, float left, float top, float cell);

    private void resolveThemeColors() {
        colorBackground = themeColor(android.R.attr.colorBackground);
        colorPrimary = themeColor(android.R.attr.textColorPrimary);
        colorSecondary = themeColor(android.R.attr.textColorSecondary);
    }

    private int themeColor(int attribute) {
        TypedValue value = new TypedValue();
        if (getContext().getTheme().resolveAttribute(attribute, value, true)) {
            if (value.resourceId != 0) {
                try {
                    ColorStateList list = getResources().getColorStateList(value.resourceId, getContext().getTheme());
                    return list.getDefaultColor();
                } catch (RuntimeException ignored) { }
            }
            if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT && value.type <= TypedValue.TYPE_LAST_COLOR_INT) return value.data;
        }
        return androidx.core.content.ContextCompat.getColor(getContext(), android.R.color.transparent);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            float dx = event.getX() - downX;
            float dy = event.getY() - downY;
            float threshold = Math.max(24f, Math.min(getWidth(), getHeight()) * 0.07f);
            if (Math.abs(dx) > threshold || Math.abs(dy) > threshold) {
                if (Math.abs(dx) > Math.abs(dy)) {
                    if (dx < 0) moveLeft();
                    else moveRight();
                } else {
                    if (dy < 0) moveUp();
                    else moveDown();
                }
            } else if (isRunning()) {
                onTap(event.getX(), getWidth());
            }
            return true;
        }
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        resolveThemeColors();
        if (columns <= 0 || rows <= 0) return;
        float cell = Math.min((getWidth() - dp(12)) / (float) columns, (getHeight() - dp(16)) / (float) rows);
        if (cell <= 0) return;
        float boardWidth = columns * cell;
        float boardHeight = rows * cell;
        float left = (getWidth() - boardWidth) / 2f;
        float top = (getHeight() - boardHeight) / 2f;
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                drawGridCell(canvas, left, top, cell, column, row);
            }
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2));
        paint.setColor(colorPrimary);
        canvas.drawLine(left, top - dp(5), left + boardWidth, top - dp(5), paint);
        canvas.drawLine(left, top + boardHeight + dp(5), left + boardWidth, top + boardHeight + dp(5), paint);

        onDrawGame(canvas, left, top, cell);

        if (gameOver) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withThemeAlpha(colorBackground, 215));
            canvas.drawRect(left, top, left + boardWidth, top + boardHeight, paint);
            paint.setColor(colorPrimary);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(20));
            canvas.drawText(getContext().getString(wallet.main.R.string.arcade_game_over), getWidth() / 2f, getHeight() / 2f, paint);
        }
    }

    protected final void drawGridCell(Canvas canvas, float left, float top, float cell, int x, int y) {
        if (x < 0 || x >= columns || y < 0 || y >= rows) return;
        float gap = Math.max(dp(1), cell * 0.08f);
        float x1 = left + x * cell + gap;
        float y1 = top + y * cell + gap;
        float x2 = left + (x + 1) * cell - gap;
        float y2 = top + (y + 1) * cell - gap;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withThemeAlpha(colorPrimary, 8));
        canvas.drawRect(x1, y1, x2, y2, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(dp(0.7f), dp(1)));
        paint.setColor(withThemeAlpha(colorSecondary, 68));
        canvas.drawRect(x1, y1, x2, y2, paint);
        float inset = Math.max(dp(2), cell * 0.16f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withThemeAlpha(colorSecondary, 16));
        canvas.drawRect(x1 + inset, y1 + inset, x2 - inset, y2 - inset, paint);
    }

    protected final void drawCell(Canvas canvas, float left, float top, float cell, int x, int y, int color) {
        if (x < 0 || x >= columns || y < 0 || y >= rows) return;
        float gap = Math.max(dp(1), cell * 0.08f);
        float x1 = left + x * cell + gap;
        float y1 = top + y * cell + gap;
        float x2 = left + (x + 1) * cell - gap;
        float y2 = top + (y + 1) * cell - gap;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(dp(1), cell * 0.055f));
        paint.setColor(colorPrimary);
        canvas.drawRect(x1, y1, x2, y2, paint);
        float inset = Math.max(dp(2), cell * 0.16f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawRect(x1 + inset, y1 + inset, x2 - inset, y2 - inset, paint);
    }

    protected final void drawShape(Canvas canvas, float left, float top, float cell,
                                   int centerX, int centerY, int[][] shape, int color) {
        int height = shape.length;
        int width = height == 0 ? 0 : shape[0].length;
        int startX = centerX - width / 2;
        int startY = centerY - height / 2;
        for (int row = 0; row < height; row++) {
            for (int column = 0; column < width; column++) {
                if (shape[row][column] != 0) {
                    drawCell(canvas, left, top, cell, startX + column, startY + row, color);
                }
            }
        }
    }

    /** Applies opacity only; RGB channels always come from the active Android theme. */
    protected final int withThemeAlpha(int themeColor, int alpha) {
        int safeAlpha = Math.max(0, Math.min(255, alpha));
        return android.graphics.Color.argb(
                safeAlpha,
                android.graphics.Color.red(themeColor),
                android.graphics.Color.green(themeColor),
                android.graphics.Color.blue(themeColor));
    }

    protected final float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(ticker);
        running = false;
        super.onDetachedFromWindow();
    }
}
