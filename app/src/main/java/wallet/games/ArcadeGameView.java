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
    private boolean gestureActive;
    private boolean gestureStayedOnBoard;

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
        onActionHeld(false);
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

    /** Hold action button for games with continuous fire/charge controls. */
    public final void setActionHeld(boolean enabled) {
        if (!running || gameOver) enabled = false;
        onActionHeld(enabled);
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
        onActionHeld(false);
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
    protected void onActionHeld(boolean enabled) { }
    protected void onTap(float x, float width) { }
    protected abstract void onDrawGame(Canvas canvas, float left, float top, float cell);

    /** Shared outlined LCD grid used by every handheld arcade game. */
    protected boolean useClassicBoardStyle() {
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
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            gestureActive = isInsideBoard(event.getX(), event.getY());
            gestureStayedOnBoard = gestureActive;
            if (gestureActive) {
                downX = event.getX();
                downY = event.getY();
            }
            return gestureActive;
        }
        if (!gestureActive) return false;
        if (action == MotionEvent.ACTION_MOVE) {
            if (!isInsideBoard(event.getX(), event.getY())) gestureStayedOnBoard = false;
            return true;
        }
        if (action == MotionEvent.ACTION_UP) {
            boolean valid = gestureStayedOnBoard && isInsideBoard(event.getX(), event.getY());
            float dx = event.getX() - downX;
            float dy = event.getY() - downY;
            gestureActive = false;
            gestureStayedOnBoard = false;
            if (!valid) return true;
            float threshold = Math.max(24f, Math.min(getWidth(), getHeight()) * 0.07f);
            if (Math.abs(dx) > threshold || Math.abs(dy) > threshold) {
                if (Math.abs(dx) > Math.abs(dy)) {
                    if (dx < 0) moveLeft(); else moveRight();
                } else {
                    if (dy < 0) moveUp(); else moveDown();
                }
            } else if (isRunning()) {
                onTap(event.getX(), getWidth());
                invalidate();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            gestureActive = false;
            gestureStayedOnBoard = false;
            return true;
        }
        return true;
    }

    private boolean isInsideBoard(float x, float y) {
        float cell = Math.min((getWidth() - dp(28)) / (float) columns,
                (getHeight() - dp(24)) / (float) rows);
        if (cell <= 0f) return false;
        float boardWidth = columns * cell;
        float boardHeight = rows * cell;
        float left = (getWidth() - boardWidth) / 2f - dp(5f);
        float top = (getHeight() - boardHeight) / 2f - dp(5f);
        return x >= left && x <= left + boardWidth + dp(10f)
                && y >= top && y <= top + boardHeight + dp(10f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        resolveThemeColors();
        if (columns <= 0 || rows <= 0) return;
        float cell = Math.min((getWidth() - dp(28)) / (float) columns, (getHeight() - dp(24)) / (float) rows);
        if (cell <= 0) return;
        float boardWidth = columns * cell;
        float boardHeight = rows * cell;
        float left = (getWidth() - boardWidth) / 2f;
        float top = (getHeight() - boardHeight) / 2f;
        RectF boardRect = new RectF(left - dp(5), top - dp(5), left + boardWidth + dp(5), top + boardHeight + dp(5));
        if (useClassicBoardStyle()) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withThemeAlpha(colorSecondary, 9));
            canvas.drawRect(boardRect, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.6f));
            paint.setColor(withThemeAlpha(colorPrimary, 205));
            canvas.drawRect(boardRect, paint);
            float inset = cell * .15f;
            float innerInset = cell * .27f;
            paint.setStrokeWidth(Math.max(dp(.65f), cell * .035f));
            for (int r = 0; r < rows; r++) {
                for (int c = 0; c < columns; c++) {
                    float x1 = left + c * cell;
                    float y1 = top + r * cell;
                    paint.setColor(withThemeAlpha(colorSecondary, 42));
                    canvas.drawRect(x1 + inset, y1 + inset,
                            x1 + cell - inset, y1 + cell - inset, paint);
                    paint.setColor(withThemeAlpha(colorSecondary, 22));
                    canvas.drawRect(x1 + innerInset, y1 + innerInset,
                            x1 + cell - innerInset, y1 + cell - innerInset, paint);
                }
            }
        } else {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withThemeAlpha(colorPrimary, 18));
            canvas.drawRoundRect(boardRect, dp(2), dp(2), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(withThemeAlpha(colorSecondary, 100));
            canvas.drawRoundRect(boardRect, dp(2), dp(2), paint);
            paint.setStrokeWidth(1f);
            paint.setColor(withThemeAlpha(colorSecondary, 55));
            for (int c = 0; c <= columns; c++) canvas.drawLine(left + c * cell, top, left + c * cell, top + boardHeight, paint);
            for (int r = 0; r <= rows; r++) canvas.drawLine(left, top + r * cell, left + r * cell, top + boardHeight, paint);
        }

        onDrawGame(canvas, left, top, cell);

        if (gameOver) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withThemeAlpha(colorBackground, 215));
            if (useClassicBoardStyle()) canvas.drawRect(boardRect, paint);
            else canvas.drawRoundRect(boardRect, dp(2), dp(2), paint);
            paint.setColor(colorPrimary);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(20));
            canvas.drawText(getContext().getString(wallet.main.R.string.arcade_game_over), getWidth() / 2f, getHeight() / 2f, paint);
        }
    }

    /** Draws the shared two-layer LCD pixel tile used by every handheld game. */
    protected void drawCell(Canvas canvas, float left, float top, float cell, int x, int y, int color) {
        if (x < 0 || x >= columns || y < 0 || y >= rows) return;
        float x1 = left + x * cell;
        float y1 = top + y * cell;
        float outer = Math.max(dp(.8f), cell * .075f);
        float inner = cell * .21f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(dp(1f), cell * .065f));
        paint.setColor(withThemeAlpha(colorPrimary, 225));
        canvas.drawRect(x1 + outer, y1 + outer, x1 + cell - outer, y1 + cell - outer, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawRect(x1 + inner, y1 + inner, x1 + cell - inner, y1 + cell - inner, paint);
        paint.setColor(withThemeAlpha(colorBackground, 35));
        canvas.drawRect(x1 + inner * 1.25f, y1 + inner * 1.25f,
                x1 + cell - inner * 1.25f, y1 + cell - inner * 1.25f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(dp(.55f), cell * .028f));
        paint.setColor(withThemeAlpha(colorPrimary, 115));
        canvas.drawRect(x1 + inner, y1 + inner, x1 + cell - inner, y1 + cell - inner, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    protected final void drawPixelSnakeSegment(Canvas canvas, float left, float top, float cell,
                                                int x, int y, int color, boolean head,
                                                int directionX, int directionY) {
        if (x < 0 || x >= columns || y < 0 || y >= rows) return;
        float x1 = left + x * cell;
        float y1 = top + y * cell;
        float inset = cell * .09f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withThemeAlpha(colorPrimary, 230));
        canvas.drawRect(x1 + inset, y1 + inset, x1 + cell - inset, y1 + cell - inset, paint);
        paint.setColor(color);
        canvas.drawRect(x1 + inset * 1.9f, y1 + inset * 1.9f,
                x1 + cell - inset * 1.9f, y1 + cell - inset * 1.9f, paint);
        paint.setColor(withThemeAlpha(colorBackground, head ? 220 : 100));
        canvas.drawRect(x1 + cell * .27f, y1 + cell * .27f,
                x1 + cell * .42f, y1 + cell * .42f, paint);
        if (head) {
            paint.setColor(withThemeAlpha(colorPrimary, 245));
            float eye = cell * .105f;
            float firstX = x1 + cell * .5f - eye;
            float firstY = y1 + cell * .5f - eye;
            if (directionX > 0) { firstX = x1 + cell * .65f; firstY = y1 + cell * .28f; }
            else if (directionX < 0) { firstX = x1 + cell * .22f; firstY = y1 + cell * .28f; }
            else if (directionY > 0) { firstX = x1 + cell * .28f; firstY = y1 + cell * .63f; }
            else { firstX = x1 + cell * .28f; firstY = y1 + cell * .22f; }
            canvas.drawRect(firstX, firstY, firstX + eye, firstY + eye, paint);
            canvas.drawRect(firstX + eye * 1.9f, firstY, firstX + eye * 2.9f, firstY + eye, paint);
        }
    }

    protected final void drawVehicle(Canvas canvas, float left, float top, float cell,
                                     int x, int y, int color) {
        drawVehicle(canvas, left, top, cell, x, y, color, 0);
    }

    protected final void drawVehicle(Canvas canvas, float left, float top, float cell,
                                     int x, int y, int color, int direction) {
        if (x < 0 || x >= columns || y < 0 || y >= rows) return;
        canvas.save();
        float cx = left + (x + .5f) * cell;
        float cy = top + (y + .5f) * cell;
        canvas.rotate(direction * 90f, cx, cy);
        float x1 = cx - cell * .34f;
        float y1 = cy - cell * .46f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withThemeAlpha(colorPrimary, 235));
        canvas.drawRect(cx - cell * .39f, cy - cell * .48f, cx + cell * .39f, cy + cell * .48f, paint);
        paint.setColor(color);
        canvas.drawRect(x1, y1, x1 + cell * .68f, y1 + cell * .92f, paint);
        paint.setColor(withThemeAlpha(colorBackground, 225));
        canvas.drawRect(cx - cell * .23f, cy - cell * .2f, cx + cell * .23f, cy + cell * .08f, paint);
        paint.setColor(withThemeAlpha(colorPrimary, 235));
        canvas.drawRect(cx - cell * .31f, cy - cell * .4f, cx - cell * .16f, cy - cell * .25f, paint);
        canvas.drawRect(cx + cell * .16f, cy - cell * .4f, cx + cell * .31f, cy - cell * .25f, paint);
        canvas.drawRect(cx - cell * .31f, cy + cell * .28f, cx - cell * .16f, cy + cell * .43f, paint);
        canvas.drawRect(cx + cell * .16f, cy + cell * .28f, cx + cell * .31f, cy + cell * .43f, paint);
        paint.setColor(withThemeAlpha(colorAccent, 230));
        canvas.drawRect(cx - cell * .12f, cy - cell * .42f, cx + cell * .12f, cy - cell * .33f, paint);
        canvas.restore();
    }

    protected final void drawTankSprite(Canvas canvas, float left, float top, float cell,
                                        int x, int y, int color) {
        drawTankSprite(canvas, left, top, cell, x, y, color, 0);
    }

    /** Direction: 0 up, 1 right, 2 down, 3 left. */
    protected final void drawTankSprite(Canvas canvas, float left, float top, float cell,
                                        int x, int y, int color, int direction) {
        if (x < 0 || x >= columns || y < 0 || y >= rows) return;
        canvas.save();
        float cx = left + (x + .5f) * cell;
        float cy = top + (y + .5f) * cell;
        canvas.rotate(direction * 90f, cx, cy);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withThemeAlpha(colorPrimary, 240));
        canvas.drawRect(cx - cell * .39f, cy - cell * .4f, cx - cell * .23f, cy + cell * .4f, paint);
        canvas.drawRect(cx + cell * .23f, cy - cell * .4f, cx + cell * .39f, cy + cell * .4f, paint);
        paint.setColor(color);
        canvas.drawRect(cx - cell * .25f, cy - cell * .37f, cx + cell * .25f, cy + cell * .37f, paint);
        paint.setColor(withThemeAlpha(colorBackground, 220));
        for (int i = 0; i < 3; i++) {
            float ty = cy - cell * .28f + i * cell * .26f;
            canvas.drawRect(cx - cell * .37f, ty, cx - cell * .25f, ty + cell * .08f, paint);
            canvas.drawRect(cx + cell * .25f, ty, cx + cell * .37f, ty + cell * .08f, paint);
        }
        paint.setColor(withThemeAlpha(colorPrimary, 245));
        canvas.drawRect(cx - cell * .12f, cy - cell * .23f, cx + cell * .12f, cy + cell * .21f, paint);
        canvas.drawRect(cx - cell * .055f, cy - cell * .51f, cx + cell * .055f, cy - cell * .13f, paint);
        paint.setColor(withThemeAlpha(colorAccent, 220));
        canvas.drawRect(cx - cell * .06f, cy - cell * .2f, cx + cell * .06f, cy + cell * .11f, paint);
        canvas.restore();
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
