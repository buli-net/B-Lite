package wallet.games;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Point;
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.List;

/** Tank game with grid-aligned monochrome tank and projectile sprites. */
public final class TankGameView extends ArcadeGameView {
    private static final int TANK_WIDTH = 5;
    private static final int TANK_HEIGHT = 5;
    private static final int TANK_HALF_WIDTH = TANK_WIDTH / 2;
    private static final int[][] TANK_UP = {
            {0, 0, 1, 0, 0},
            {1, 0, 1, 0, 1},
            {1, 1, 1, 1, 1},
            {1, 1, 1, 1, 1},
            {1, 0, 1, 0, 1}
    };
    private static final int[][] TANK_DOWN = {
            {1, 0, 1, 0, 1},
            {1, 1, 1, 1, 1},
            {1, 1, 1, 1, 1},
            {1, 0, 1, 0, 1},
            {0, 0, 1, 0, 0}
    };

    private final List<Point> enemies = new ArrayList<>();
    private final List<Point> bullets = new ArrayList<>();
    private int playerX;
    private int playerY;

    public TankGameView(Context context) {
        super(context);
    }

    public TankGameView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public TankGameView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onInitializeGame() {
        columns = 15;
        rows = 20;
        enemies.clear();
        bullets.clear();
        playerX = columns / 2;
        playerY = rows - TANK_HEIGHT - 1;
    }

    @Override
    protected void onGameTick() {
        for (int i = enemies.size() - 1; i >= 0; i--) {
            Point enemy = enemies.get(i);
            enemy.y++;
            if (horizontalSpritesOverlap(enemy.x, playerX)
                    && enemy.y + TANK_HEIGHT > playerY
                    && enemy.y < playerY + TANK_HEIGHT) {
                endGame();
                return;
            }
            if (enemy.y >= rows) enemies.remove(i);
        }

        for (int i = bullets.size() - 1; i >= 0; i--) {
            Point bullet = bullets.get(i);
            bullet.y--;
            if (bullet.y < 0) {
                bullets.remove(i);
                continue;
            }
            boolean hit = false;
            for (int j = enemies.size() - 1; j >= 0; j--) {
                Point enemy = enemies.get(j);
                if (bullet.x >= enemy.x - TANK_HALF_WIDTH
                        && bullet.x <= enemy.x + TANK_HALF_WIDTH
                        && bullet.y >= enemy.y && bullet.y < enemy.y + TANK_HEIGHT) {
                    enemies.remove(j);
                    score += 10;
                    updateLevelAndNotify();
                    hit = true;
                    break;
                }
            }
            if (hit) bullets.remove(i);
        }

        if (ticks % 3 == 0 && random.nextFloat() < 0.78f) {
            int x = TANK_HALF_WIDTH + random.nextInt(columns - TANK_WIDTH + 1);
            boolean occupied = false;
            for (Point enemy : enemies) {
                if (horizontalSpritesOverlap(enemy.x, x) && enemy.y < TANK_HEIGHT + 2) {
                    occupied = true;
                    break;
                }
            }
            if (!occupied) enemies.add(new Point(x, 0));
        }
        if (ticks % 4 == 0) addScore(1);
    }

    @Override
    protected long getTickDelay() {
        return Math.max(190, 600 - (level - 1L) * 24L);
    }

    @Override
    protected int getPointsPerLevel() {
        return 500;
    }

    @Override
    protected void onMoveLeft() {
        playerX = Math.max(TANK_HALF_WIDTH, playerX - 1);
    }

    @Override
    protected void onMoveRight() {
        playerX = Math.min(columns - TANK_HALF_WIDTH - 1, playerX + 1);
    }

    @Override
    protected void onMoveUp() {
        playerY = Math.max(rows / 2, playerY - 1);
    }

    @Override
    protected void onMoveDown() {
        playerY = Math.min(rows - TANK_HEIGHT - 1, playerY + 1);
    }

    @Override
    protected void onAction() {
        fire();
    }

    @Override
    protected void onTap(float x, float width) {
        fire();
    }

    private void fire() {
        if (bullets.size() < 4) bullets.add(new Point(playerX, playerY - 1));
    }

    private static boolean horizontalSpritesOverlap(int firstCenter, int secondCenter) {
        return Math.abs(firstCenter - secondCenter) < TANK_WIDTH;
    }

    @Override
    protected void onSaveGameState(android.os.Bundle outState) {
        outState.putBoolean("tank_pixel_layout", true);
        outState.putIntArray("tank_enemies", flattenPoints(enemies));
        outState.putIntArray("tank_bullets", flattenPoints(bullets));
        outState.putInt("tank_player_x", playerX);
        outState.putInt("tank_player_y", playerY);
    }

    @Override
    protected void onRestoreGameState(android.os.Bundle state) {
        columns = 15;
        rows = 20;
        enemies.clear();
        bullets.clear();
        boolean pixelLayout = state.getBoolean("tank_pixel_layout", false);
        int legacyColumnOffset = pixelLayout ? 0 : 2;
        restorePoints(enemies, state.getIntArray("tank_enemies"), legacyColumnOffset);
        restorePoints(bullets, state.getIntArray("tank_bullets"), legacyColumnOffset);
        int restoredPlayerX = state.getInt("tank_player_x", columns / 2) + legacyColumnOffset;
        playerX = Math.max(TANK_HALF_WIDTH,
                Math.min(columns - TANK_HALF_WIDTH - 1, restoredPlayerX));
        playerY = Math.max(rows / 2, Math.min(rows - TANK_HEIGHT - 1,
                state.getInt("tank_player_y", rows - TANK_HEIGHT - 1)));
    }

    private static int[] flattenPoints(List<Point> points) {
        int[] result = new int[points.size() * 2];
        for (int i = 0; i < points.size(); i++) {
            result[i * 2] = points.get(i).x;
            result[i * 2 + 1] = points.get(i).y;
        }
        return result;
    }

    private static void restorePoints(List<Point> target, int[] positions, int columnOffset) {
        if (positions == null) return;
        for (int i = 0; i + 1 < positions.length; i += 2) {
            target.add(new Point(positions[i] + columnOffset, positions[i + 1]));
        }
    }

    @Override
    protected void onDrawGame(Canvas canvas, float left, float top, float cell) {
        for (Point enemy : enemies) {
            drawPixelSprite(canvas, left, top, cell,
                    enemy.x - TANK_HALF_WIDTH, enemy.y, TANK_DOWN, colorSecondary);
        }
        for (Point bullet : bullets) {
            drawPixelCell(canvas, left, top, cell, bullet.x, bullet.y, colorAccent);
        }
        drawPixelSprite(canvas, left, top, cell,
                playerX - TANK_HALF_WIDTH, playerY, TANK_UP, colorAccent);
    }
}
