package wallet.games;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Point;
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.List;

/** Three-lane racing game with grid-aligned monochrome vehicle sprites. */
public final class RacingGameView extends ArcadeGameView {
    private static final int LANE_COUNT = 3;
    private static final int LANE_WIDTH = 5;
    private static final int CAR_HEIGHT = 5;
    // Compact top-down arcade car: body, windscreen, bonnet and wheel cut-outs.
    private static final int[][] CAR_UP = {
            {0, 1, 0},
            {1, 1, 1},
            {1, 0, 1},
            {1, 1, 1},
            {1, 0, 1}
    };
    private static final int[][] CAR_DOWN = {
            {1, 0, 1},
            {1, 1, 1},
            {1, 0, 1},
            {1, 1, 1},
            {0, 1, 0}
    };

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
        columns = LANE_COUNT * LANE_WIDTH;
        rows = 21;
        obstacles.clear();
        lane = LANE_COUNT / 2;
        speedBoostTicks = 0;
        boost = false;
    }

    @Override
    protected void onGameTick() {
        if (speedBoostTicks > 0) speedBoostTicks--;
        int playerY = rows - CAR_HEIGHT - 1;
        for (int i = obstacles.size() - 1; i >= 0; i--) {
            Point obstacle = obstacles.get(i);
            obstacle.y++;
            if (obstacle.x == lane && obstacle.y + CAR_HEIGHT > playerY) {
                endGame();
                return;
            }
            if (obstacle.y >= rows) {
                obstacles.remove(i);
                score += 5;
            }
        }
        // Keep the road readable and never form a wall across all three lanes.
        if (ticks % 5 == 0 && random.nextFloat() < 0.55f) {
            boolean[] blockedLanes = new boolean[LANE_COUNT];
            int blockedCount = 0;
            for (Point obstacle : obstacles) {
                if (obstacle.y < CAR_HEIGHT + 2 && !blockedLanes[obstacle.x]) {
                    blockedLanes[obstacle.x] = true;
                    blockedCount++;
                }
            }
            if (blockedCount < LANE_COUNT - 1) {
                int startLane = random.nextInt(LANE_COUNT);
                for (int offset = 0; offset < LANE_COUNT; offset++) {
                    int candidate = (startLane + offset) % LANE_COUNT;
                    if (!blockedLanes[candidate]) {
                        obstacles.add(new Point(candidate, 0));
                        break;
                    }
                }
            }
        }
        if (ticks % 2 == 0) addScore(1);
    }

    @Override
    protected long getTickDelay() {
        return Math.max(180, 620 - (level - 1L) * 26L
                - ((boost || speedBoostTicks > 0) ? 90 : 0));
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
        lane = Math.min(LANE_COUNT - 1, lane + 1);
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
        outState.putBoolean("racing_pixel_layout", true);
        outState.putIntArray("racing_obstacles", positions);
        outState.putInt("racing_lane", lane);
        outState.putInt("racing_boost_ticks", speedBoostTicks);
    }

    @Override
    protected void onRestoreGameState(android.os.Bundle state) {
        columns = LANE_COUNT * LANE_WIDTH;
        rows = 21;
        obstacles.clear();
        boolean pixelLayout = state.getBoolean("racing_pixel_layout", false);
        int[] positions = state.getIntArray("racing_obstacles");
        if (positions != null) {
            for (int i = 0; i + 1 < positions.length; i += 2) {
                int restoredLane = pixelLayout
                        ? positions[i]
                        : Math.round(positions[i] / 3f);
                restoredLane = Math.max(0, Math.min(LANE_COUNT - 1, restoredLane));
                obstacles.add(new Point(restoredLane, positions[i + 1]));
            }
        }
        int restoredLane = state.getInt("racing_lane", LANE_COUNT / 2);
        if (!pixelLayout) restoredLane = Math.round(restoredLane / 3f);
        lane = Math.max(0, Math.min(LANE_COUNT - 1, restoredLane));
        speedBoostTicks = state.getInt("racing_boost_ticks", 0);
        boost = false;
    }

    @Override
    protected void onDrawGame(Canvas canvas, float left, float top, float cell) {
        // Dashed lane dividers remain visible from top to bottom, including empty stretches.
        int dividerColor = withThemeAlpha(colorSecondary, 125);
        for (int divider : new int[]{LANE_WIDTH - 1, LANE_WIDTH * 2 - 1}) {
            for (int y = 1; y < rows; y += 4) {
                drawPixelCell(canvas, left, top, cell, divider, y, dividerColor);
                if (y + 1 < rows) {
                    drawPixelCell(canvas, left, top, cell, divider, y + 1, dividerColor);
                }
            }
        }

        for (Point obstacle : obstacles) {
            drawPixelSprite(canvas, left, top, cell,
                    obstacle.x * LANE_WIDTH + 1, obstacle.y, CAR_DOWN, colorSecondary);
        }
        drawPixelSprite(canvas, left, top, cell,
                lane * LANE_WIDTH + 1, rows - CAR_HEIGHT - 1, CAR_UP, colorAccent);
    }
}
