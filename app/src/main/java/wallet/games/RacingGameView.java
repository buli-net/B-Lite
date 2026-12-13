package wallet.games;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.RectF;
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.List;

/** Lane racing obstacles, steering and hold-to-boost mechanics. */
public final class RacingGameView extends ArcadeGameView {
    private final List<Point> obstacles = new ArrayList<>();
    private int lane;
    private int speedBoostTicks;
    private boolean boost;

    public RacingGameView(Context context) {
        super(context);
    }

    public RacingGameView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public RacingGameView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onInitializeGame() {
        columns = 7;
        rows = 14;
        obstacles.clear();
        lane = columns / 2;
        speedBoostTicks = 0;
        boost = false;
    }

    @Override
    protected void onGameTick() {
        if (speedBoostTicks > 0) speedBoostTicks--;
        for (int i = obstacles.size() - 1; i >= 0; i--) {
            Point obstacle = obstacles.get(i);
            obstacle.y++;
            if (obstacle.y >= rows - 2 && obstacle.x == lane) {
                endGame();
                return;
            }
            if (obstacle.y >= rows) {
                obstacles.remove(i);
                score += 5;
            }
        }
        if (random.nextFloat() < 0.46f) {
            int newLane = random.nextInt(columns);
            boolean occupied = false;
            for (Point obstacle : obstacles) {
                if (obstacle.y < 3 && obstacle.x == newLane) occupied = true;
            }
            if (!occupied) obstacles.add(new Point(newLane, 0));
        }
        if (ticks % 2 == 0) addScore(1);
    }

    @Override
    protected long getTickDelay() {
        return Math.max(180, 620 - (level - 1L) * 26L - ((boost || speedBoostTicks > 0) ? 90 : 0));
    }

    @Override
    protected int getPointsPerLevel() {
        return 500;
    }

    @Override
    protected void onMoveLeft() {
        lane = Math.max(0, lane - 1);
    }

    @Override
    protected void onMoveRight() {
        lane = Math.min(columns - 1, lane + 1);
    }

    @Override
    protected void onMoveUp() {
        speedBoostTicks = 12;
    }

    @Override
    protected void onMoveDown() {
        speedBoostTicks = 0;
    }

    @Override
    protected void onAction() {
        speedBoostTicks = 12;
    }

    @Override
    protected void onBoostChanged(boolean enabled) {
        boost = enabled;
    }

    @Override
    protected void onTap(float x, float width) {
        if (x < width / 2f) onMoveLeft();
        else onMoveRight();
        refreshBoard();
    }

    @Override
    protected void onSaveGameState(android.os.Bundle outState) {
        int[] positions = new int[obstacles.size() * 2];
        for (int i = 0; i < obstacles.size(); i++) {
            positions[i * 2] = obstacles.get(i).x;
            positions[i * 2 + 1] = obstacles.get(i).y;
        }
        outState.putIntArray("racing_obstacles", positions);
        outState.putInt("racing_lane", lane);
        outState.putInt("racing_boost_ticks", speedBoostTicks);
    }

    @Override
    protected void onRestoreGameState(android.os.Bundle state) {
        columns = 7;
        rows = 14;
        obstacles.clear();
        int[] positions = state.getIntArray("racing_obstacles");
        if (positions != null) {
            for (int i = 0; i + 1 < positions.length; i += 2) {
                int x = positions[i];
                int y = positions[i + 1];
                if (x >= 0 && x < columns && y >= 0 && y < rows + 2) {
                    obstacles.add(new Point(x, y));
                }
            }
        }
        lane = Math.max(0, Math.min(columns - 1, state.getInt("racing_lane", columns / 2)));
        speedBoostTicks = Math.max(0, state.getInt("racing_boost_ticks", 0));
        boost = false;
    }

    @Override
    protected void onDrawBoardBackground(Canvas canvas, RectF boardRect,
                                         float left, float top, float cell) {
        float right = left + columns * cell;
        float bottom = top + rows * cell;
        int shoulder = blendThemeColors(colorSecondary, colorBackground, 0.42f);
        int asphalt = blendThemeColors(colorBackground, colorPrimary, 0.18f);
        int roadEdge = blendThemeColors(colorPrimary, colorBackground, 0.72f);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(shoulder);
        canvas.drawRoundRect(boardRect, dp(2f), dp(2f), paint);
        paint.setColor(asphalt);
        canvas.drawRect(left, top, right, bottom, paint);

        // Solid edge lines frame the road like a classic top-down racer.
        float edgeWidth = Math.max(1f, cell * 0.075f);
        paint.setColor(withThemeAlpha(roadEdge, 220));
        canvas.drawRect(left + cell * 0.16f, top, left + cell * 0.16f + edgeWidth, bottom, paint);
        canvas.drawRect(right - cell * 0.16f - edgeWidth, top, right - cell * 0.16f, bottom, paint);

        // Broken white lane dividers make the roadway immediately recognizable.
        paint.setColor(withThemeAlpha(colorPrimary, 145));
        float dashWidth = Math.max(1f, cell * 0.055f);
        float dashHeight = cell * 0.56f;
        float gap = cell * 0.48f;
        float dashPeriod = dashHeight + gap;
        float dashOffset = (ticks * (boost || speedBoostTicks > 0 ? 0.17f : 0.09f) * cell)
                % dashPeriod;
        for (int divider = 1; divider <= 2; divider++) {
            float x = left + columns * cell * divider / 3f;
            for (float y = top - dashOffset; y < bottom; y += dashPeriod) {
                float dashTop = Math.max(top, y);
                float dashBottom = Math.min(bottom, y + dashHeight);
                if (dashBottom > dashTop) {
                    canvas.drawRect(x - dashWidth / 2f, dashTop, x + dashWidth / 2f,
                            dashBottom, paint);
                }
            }
        }

        // Short shoulder marks add a little pixel-racer motion without cluttering the road.
        paint.setColor(withThemeAlpha(colorPrimary, 78));
        float markWidth = cell * 0.11f;
        float markHeight = cell * 0.24f;
        float shoulderOffset = (ticks * (boost || speedBoostTicks > 0 ? 0.18f : 0.10f) * cell)
                % (cell * 1.35f);
        for (float y = top - shoulderOffset; y < bottom; y += cell * 1.35f) {
            float markTop = Math.max(top, y);
            float markBottom = Math.min(bottom, y + markHeight);
            if (markBottom <= markTop) continue;
            canvas.drawRect(left + cell * 0.035f, markTop,
                    left + cell * 0.035f + markWidth, markBottom, paint);
            canvas.drawRect(right - cell * 0.035f - markWidth, markTop,
                    right - cell * 0.035f, markBottom, paint);
        }
    }

    @Override
    protected boolean shouldDrawBoardGrid() {
        return false;
    }

    @Override
    protected void onDrawGame(Canvas canvas, float left, float top, float cell) {
        for (Point obstacle : obstacles) {
            drawCarSprite(canvas, left, top, cell, obstacle.x, obstacle.y,
                    colorSecondary, true);
        }
        drawCarSprite(canvas, left, top, cell, lane, rows - 2, colorAccent, false);
    }

    /** Draws a recognizable top-down pixel car. The local sprite faces upward by default. */
    private void drawCarSprite(Canvas canvas, float left, float top, float cell,
                               int column, int row, int bodyColor, boolean facingDown) {
        float centerX = left + (column + 0.5f) * cell;
        float centerY = top + (row + 0.75f) * cell;
        int outline = colorPrimary;
        int shade = blendThemeColors(bodyColor, colorBackground, 0.72f);
        int highlight = blendThemeColors(bodyColor, colorPrimary, 0.72f);
        int glass = blendThemeColors(colorPrimary, colorBackground, 0.72f);
        int tire = blendThemeColors(colorPrimary, colorBackground, 0.84f);

        boolean oldAntiAlias = paint.isAntiAlias();
        paint.setAntiAlias(false);
        int save = canvas.save();
        canvas.translate(centerX, centerY);
        if (facingDown) canvas.scale(1f, -1f);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(tire);
        float wheelWidth = cell * 0.19f;
        float wheelHeight = cell * 0.36f;
        float wheelX = cell * 0.34f;
        canvas.drawRect(-wheelX - wheelWidth / 2f, -cell * 0.49f,
                -wheelX + wheelWidth / 2f, -cell * 0.49f + wheelHeight, paint);
        canvas.drawRect(wheelX - wheelWidth / 2f, -cell * 0.49f,
                wheelX + wheelWidth / 2f, -cell * 0.49f + wheelHeight, paint);
        canvas.drawRect(-wheelX - wheelWidth / 2f, cell * 0.15f,
                -wheelX + wheelWidth / 2f, cell * 0.15f + wheelHeight, paint);
        canvas.drawRect(wheelX - wheelWidth / 2f, cell * 0.15f,
                wheelX + wheelWidth / 2f, cell * 0.15f + wheelHeight, paint);

        Path body = new Path();
        body.moveTo(-cell * 0.22f, -cell * 0.73f);
        body.lineTo(cell * 0.22f, -cell * 0.73f);
        body.lineTo(cell * 0.34f, -cell * 0.45f);
        body.lineTo(cell * 0.34f, cell * 0.51f);
        body.lineTo(cell * 0.23f, cell * 0.72f);
        body.lineTo(-cell * 0.23f, cell * 0.72f);
        body.lineTo(-cell * 0.34f, cell * 0.51f);
        body.lineTo(-cell * 0.34f, -cell * 0.45f);
        body.close();
        paint.setColor(outline);
        canvas.drawPath(body, paint);

        Path innerBody = new Path();
        innerBody.moveTo(-cell * 0.18f, -cell * 0.66f);
        innerBody.lineTo(cell * 0.18f, -cell * 0.66f);
        innerBody.lineTo(cell * 0.28f, -cell * 0.41f);
        innerBody.lineTo(cell * 0.28f, cell * 0.47f);
        innerBody.lineTo(cell * 0.19f, cell * 0.64f);
        innerBody.lineTo(-cell * 0.19f, cell * 0.64f);
        innerBody.lineTo(-cell * 0.28f, cell * 0.47f);
        innerBody.lineTo(-cell * 0.28f, -cell * 0.41f);
        innerBody.close();
        paint.setColor(bodyColor);
        canvas.drawPath(innerBody, paint);

        // Hood, windshield, roof and rear window are separate pixel panels.
        paint.setColor(highlight);
        canvas.drawRect(-cell * 0.19f, -cell * 0.58f,
                cell * 0.19f, -cell * 0.39f, paint);
        paint.setColor(glass);
        canvas.drawRect(-cell * 0.215f, -cell * 0.31f,
                cell * 0.215f, -cell * 0.045f, paint);
        paint.setColor(withThemeAlpha(colorPrimary, 90));
        canvas.drawRect(-cell * 0.215f, -cell * 0.31f,
                -cell * 0.165f, -cell * 0.045f, paint);
        canvas.drawRect(cell * 0.165f, -cell * 0.31f,
                cell * 0.215f, -cell * 0.045f, paint);
        paint.setColor(shade);
        canvas.drawRect(-cell * 0.20f, cell * 0.15f,
                cell * 0.20f, cell * 0.37f, paint);
        paint.setColor(highlight);
        canvas.drawRect(-cell * 0.12f, cell * 0.43f,
                cell * 0.12f, cell * 0.53f, paint);

        // Four corner lamps and side trim finish the silhouette at small pixel sizes.
        paint.setColor(colorPrimary);
        float lampWidth = cell * 0.12f;
        float lampHeight = cell * 0.075f;
        canvas.drawRect(-cell * 0.255f, -cell * 0.69f,
                -cell * 0.255f + lampWidth, -cell * 0.69f + lampHeight, paint);
        canvas.drawRect(cell * 0.255f - lampWidth, -cell * 0.69f,
                cell * 0.255f, -cell * 0.69f + lampHeight, paint);
        paint.setColor(withThemeAlpha(colorPrimary, 165));
        canvas.drawRect(-cell * 0.30f, -cell * 0.05f,
                -cell * 0.25f, cell * 0.17f, paint);
        canvas.drawRect(cell * 0.25f, -cell * 0.05f,
                cell * 0.30f, cell * 0.17f, paint);

        canvas.restoreToCount(save);
        paint.setAntiAlias(oldAntiAlias);
    }
}
