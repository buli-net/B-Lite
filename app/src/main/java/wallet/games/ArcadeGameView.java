package wallet.games;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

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

    protected final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Random random = new Random();
    protected int columns;
    protected int rows;
    protected int score;
    protected int level = 1;
    protected int ticks;
    protected int colorBackground;
    protected int colorPrimary;
    protected int colorSecondary;
    protected int colorAccent;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Listener listener;
    private boolean running;
    private boolean gameOver;
    private boolean initialized;
    private float downX;
    private float downY;
    private float lastBoardCellSize = -1f;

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
    public ArcadeGameView(Context context, AttributeSet attrs) {
        super(context, attrs);
        initializeView();
    }
    public ArcadeGameView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initializeView();
    }

    private void initializeView() {
        setFocusable(true);
        setClickable(true);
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
    protected abstract int getPointsPerLevel();
    protected abstract void onMoveLeft();
    protected abstract void onMoveRight();
    protected abstract void onMoveUp();
    protected abstract void onMoveDown();
    protected abstract void onAction();
    protected void onBoostChanged(boolean enabled) { }
    protected void onTap(float x, float width) { }
    protected abstract void onDrawGame(Canvas canvas, float left, float top, float cell);

    /** Optional space reserved above the playfield for game-specific status or previews. */
    protected float getBoardTopInset() {
        return 0f;
    }

    /** Allows a game with a side preview to keep its preview cells in scale with the board. */
    protected float getMaximumBoardCellSize(float calculatedCellSize) {
        return calculatedCellSize;
    }

    /** Called only when the measured board-cell size changes. */
    protected void onBoardCellSizeChanged(float cellSize) { }

    /** Lets a game draw a themed playfield instead of the generic cell grid. */
    protected void onDrawBoardBackground(Canvas canvas, RectF boardRect,
                                         float left, float top, float cell) { }

    /** Games with roads or terrain can replace the generic grid with their own field. */
    protected boolean shouldDrawBoardGrid() {
        return true;
    }

    private void resolveThemeColors() {
        colorBackground = themeColor(android.R.attr.colorBackground);
        colorPrimary = themeColor(android.R.attr.textColorPrimary);
        colorSecondary = themeColor(android.R.attr.textColorSecondary);
        colorAccent = themeColor(android.R.attr.colorAccent);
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
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                setPressed(true);
                return true;

            case MotionEvent.ACTION_UP: {
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;
                float contentWidth = Math.max(0f,
                        getWidth() - getPaddingLeft() - getPaddingRight());
                float contentHeight = Math.max(0f,
                        getHeight() - getPaddingTop() - getPaddingBottom());
                float touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                float threshold = Math.max(touchSlop * 2f,
                        Math.min(contentWidth, contentHeight) * 0.07f);
                setPressed(false);

                if (Math.abs(dx) > threshold || Math.abs(dy) > threshold) {
                    if (Math.abs(dx) > Math.abs(dy)) {
                        if (dx < 0f) moveLeft();
                        else moveRight();
                    } else {
                        if (dy < 0f) moveUp();
                        else moveDown();
                    }
                } else if (isRunning()) {
                    performClick();
                    onTap(event.getX() - getPaddingLeft(), contentWidth);
                } else {
                    performClick();
                }
                return true;
            }

            case MotionEvent.ACTION_CANCEL:
                setPressed(false);
                return true;

            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        resolveThemeColors();
        if (columns <= 0 || rows <= 0) return;

        float contentLeft = getPaddingLeft();
        float contentTop = getPaddingTop();
        float contentWidth = Math.max(0f,
                getWidth() - getPaddingLeft() - getPaddingRight());
        float contentHeight = Math.max(0f,
                getHeight() - getPaddingTop() - getPaddingBottom());
        float topInset = Math.min(contentHeight, Math.max(0f, getBoardTopInset()));
        float availableHeight = Math.max(0f, contentHeight - topInset - dp(24f));
        float availableWidth = Math.max(0f, contentWidth - dp(28f));
        float cell = Math.min(availableWidth / (float) columns, availableHeight / rows);
        cell = Math.min(cell, Math.max(0f, getMaximumBoardCellSize(cell)));
        if (cell <= 0f) return;

        if (Math.abs(lastBoardCellSize - cell) >= 0.25f) {
            lastBoardCellSize = cell;
            onBoardCellSizeChanged(cell);
        }

        float boardWidth = columns * cell;
        float boardHeight = rows * cell;
        float left = contentLeft + (contentWidth - boardWidth) / 2f;
        float verticalContentHeight = Math.max(0f, contentHeight - topInset);
        float top = contentTop + topInset + (verticalContentHeight - boardHeight) / 2f;
        RectF boardRect = new RectF(left - dp(5), top - dp(5), left + boardWidth + dp(5), top + boardHeight + dp(5));
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withThemeAlpha(colorPrimary, 18));
        canvas.drawRoundRect(boardRect, dp(2), dp(2), paint);

        onDrawBoardBackground(canvas, boardRect, left, top, cell);

        if (shouldDrawBoardGrid()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1f);
            paint.setColor(withThemeAlpha(colorSecondary, 55));
            for (int c = 0; c <= columns; c++) {
                canvas.drawLine(left + c * cell, top, left + c * cell, top + boardHeight, paint);
            }
            for (int r = 0; r <= rows; r++) {
                canvas.drawLine(left, top + r * cell, left + boardWidth, top + r * cell, paint);
            }
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(withThemeAlpha(colorSecondary, 150));
        canvas.drawRoundRect(boardRect, dp(2), dp(2), paint);

        onDrawGame(canvas, left, top, cell);

        if (gameOver) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withThemeAlpha(colorBackground, 215));
            canvas.drawRoundRect(boardRect, dp(2), dp(2), paint);
            paint.setColor(colorPrimary);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(20));
            canvas.drawText(getContext().getString(wallet.main.R.string.arcade_game_over),
                    contentLeft + contentWidth / 2f,
                    contentTop + contentHeight / 2f, paint);
        }
    }

    protected final void drawCell(Canvas canvas, float left, float top, float cell, int x, int y, int color) {
        if (x < 0 || x >= columns || y < 0 || y >= rows) return;
        float gap = Math.max(1f, cell * 0.08f);
        float x1 = left + x * cell + gap;
        float y1 = top + y * cell + gap;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawRoundRect(x1, y1, x1 + cell - gap * 2, y1 + cell - gap * 2,
                Math.max(1f, cell * 0.12f), Math.max(1f, cell * 0.12f), paint);
    }

    /** Blends two active theme colors without introducing a fixed light/dark palette. */
    protected final int blendThemeColors(int foreground, int background, float foregroundWeight) {
        float weight = Math.max(0f, Math.min(1f, foregroundWeight));
        float inverse = 1f - weight;
        int red = Math.round(android.graphics.Color.red(foreground) * weight
                + android.graphics.Color.red(background) * inverse);
        int green = Math.round(android.graphics.Color.green(foreground) * weight
                + android.graphics.Color.green(background) * inverse);
        int blue = Math.round(android.graphics.Color.blue(foreground) * weight
                + android.graphics.Color.blue(background) * inverse);
        return android.graphics.Color.rgb(red, green, blue);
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
