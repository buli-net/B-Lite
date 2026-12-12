package wallet.games;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Point;
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Handheld-style top-down tank battle with directional movement and held fire. */
public final class TankGameView extends ArcadeGameView {
    private static final int UP = 0;
    private static final int RIGHT = 1;
    private static final int DOWN = 2;
    private static final int LEFT = 3;
    private static final int[] DX = {0, 1, 0, -1};
    private static final int[] DY = {-1, 0, 1, 0};

    private static final class Tank {
        int x;
        int y;
        int direction;

        Tank(int x, int y, int direction) {
            this.x = x;
            this.y = y;
            this.direction = direction;
        }
    }

    private static final class Shot {
        int x;
        int y;
        int direction;
        boolean enemy;

        Shot(int x, int y, int direction, boolean enemy) {
            this.x = x;
            this.y = y;
            this.direction = direction;
            this.enemy = enemy;
        }
    }

    private final List<Tank> enemies = new ArrayList<>();
    private final List<Shot> shots = new ArrayList<>();
    private int[][] terrain;
    private int playerX;
    private int playerY;
    private int playerDirection = UP;
    private int lives = 3;
    private int fireCooldown;
    private int spawnCooldown;
    private int invulnerableTicks;
    private int defeatedEnemies;
    private boolean firing;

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
        columns = 13;
        rows = 17;
        terrain = createTerrain();
        enemies.clear();
        shots.clear();
        playerX = columns / 2;
        playerY = rows - 3;
        playerDirection = UP;
        lives = 3;
        fireCooldown = 0;
        spawnCooldown = 4;
        invulnerableTicks = 0;
        defeatedEnemies = 0;
        firing = false;
    }

    private int[][] createTerrain() {
        int[][] map = new int[rows][columns];
        // Broken brick rows leave multiple routes through the battlefield.
        setBricks(map, 2, 1, 2, 3, 9, 10, 11);
        setBricks(map, 4, 0, 1, 2, 10, 11, 12);
        map[5][6] = 2;
        setBricks(map, 6, 3, 4, 8, 9);
        setBricks(map, 8, 1, 2, 10, 11);
        map[8][6] = 2;
        setBricks(map, 9, 4, 5, 7, 8);
        setBricks(map, 11, 2, 3, 9, 10);
        map[12][6] = 2;
        setBricks(map, 13, 1, 2, 10, 11);
        setBricks(map, 14, 4, 5, 7, 8);
        // Headquarters and short protective brick walls.
        map[rows - 1][columns / 2] = 3;
        map[rows - 2][columns / 2 - 1] = 1;
        map[rows - 2][columns / 2 + 1] = 1;
        map[rows - 3][columns / 2 - 1] = 1;
        map[rows - 3][columns / 2 + 1] = 1;
        return map;
    }

    private static void setBricks(int[][] map, int row, int... columns) {
        for (int column : columns) map[row][column] = 1;
    }

    @Override
    protected void onGameTick() {
        if (fireCooldown > 0) fireCooldown--;
        if (invulnerableTicks > 0) invulnerableTicks--;
        if (firing && fireCooldown == 0) firePlayerShot();

        moveShots();
        if (!isRunning()) return;

        if (ticks % 2 == 0) moveEnemies();
        if (!isRunning()) return;

        if (--spawnCooldown <= 0) {
            spawnEnemy();
            spawnCooldown = Math.max(12, 28 - level * 2);
        }
        if (ticks % 5 == 0) addScore(1);
    }

    private void moveShots() {
        Iterator<Shot> iterator = shots.iterator();
        while (iterator.hasNext()) {
            Shot shot = iterator.next();
            shot.x += DX[shot.direction];
            shot.y += DY[shot.direction];
            if (!inside(shot.x, shot.y)) {
                iterator.remove();
                continue;
            }

            int tile = terrain[shot.y][shot.x];
            if (tile == 1) {
                terrain[shot.y][shot.x] = 0;
                if (!shot.enemy) addScore(5);
                iterator.remove();
                continue;
            }
            if (tile == 2) {
                iterator.remove();
                continue;
            }
            if (tile == 3) {
                if (shot.enemy) endGame();
                iterator.remove();
                if (!isRunning()) return;
                continue;
            }

            boolean removed = false;
            if (shot.enemy) {
                if (shot.x == playerX && shot.y == playerY && invulnerableTicks == 0) {
                    loseLife();
                    removed = true;
                }
            } else {
                for (int i = enemies.size() - 1; i >= 0; i--) {
                    Tank enemy = enemies.get(i);
                    if (enemy.x == shot.x && enemy.y == shot.y) {
                        enemies.remove(i);
                        defeatedEnemies++;
                        addScore(100);
                        removed = true;
                        break;
                    }
                }
            }
            if (removed) iterator.remove();
            if (!isRunning()) return;
        }
    }

    private void moveEnemies() {
        for (Tank enemy : enemies) {
            if (random.nextInt(5) == 0) {
                int target = directionTowardPlayer(enemy);
                if (target >= 0 && random.nextBoolean()) enemy.direction = target;
                else enemy.direction = random.nextInt(4);
            }
            if (!tryMoveEnemy(enemy)) {
                enemy.direction = random.nextInt(4);
                tryMoveEnemy(enemy);
            }
            if (random.nextInt(Math.max(5, 12 - level / 2)) == 0) {
                fireEnemyShot(enemy);
            }
            if (enemy.x == playerX && enemy.y == playerY && invulnerableTicks == 0) {
                loseLife();
                if (!isRunning()) return;
            }
            if (enemy.y >= rows - 2 && enemy.x == columns / 2) {
                // Enemy tanks reaching the headquarters destroy the base.
                endGame();
                return;
            }
        }
    }

    private int directionTowardPlayer(Tank enemy) {
        if (enemy.x == playerX && enemy.y > playerY) return UP;
        if (enemy.x == playerX && enemy.y < playerY) return DOWN;
        if (enemy.y == playerY && enemy.x > playerX) return LEFT;
        if (enemy.y == playerY && enemy.x < playerX) return RIGHT;
        return -1;
    }

    private boolean tryMoveEnemy(Tank enemy) {
        int nextX = enemy.x + DX[enemy.direction];
        int nextY = enemy.y + DY[enemy.direction];
        if (!inside(nextX, nextY) || terrain[nextY][nextX] != 0
                || (nextX == playerX && nextY == playerY)) return false;
        for (Tank other : enemies) {
            if (other != enemy && other.x == nextX && other.y == nextY) return false;
        }
        enemy.x = nextX;
        enemy.y = nextY;
        return true;
    }

    private void spawnEnemy() {
        if (enemies.size() >= Math.min(5, 2 + level / 3)) return;
        int[] spawnColumns = {1, columns / 2, columns - 2};
        for (int attempt = 0; attempt < spawnColumns.length; attempt++) {
            int column = spawnColumns[(ticks / 3 + attempt) % spawnColumns.length];
            if (terrain[0][column] != 0 || isTankAt(column, 0)) continue;
            enemies.add(new Tank(column, 0, DOWN));
            return;
        }
    }

    private boolean isTankAt(int x, int y) {
        for (Tank enemy : enemies) if (enemy.x == x && enemy.y == y) return true;
        return false;
    }

    private void firePlayerShot() {
        if (shots.size() >= 7) return;
        int x = playerX + DX[playerDirection];
        int y = playerY + DY[playerDirection];
        if (inside(x, y)) shots.add(new Shot(x, y, playerDirection, false));
        fireCooldown = 3;
        refreshBoard();
    }

    private void fireEnemyShot(Tank enemy) {
        if (shots.size() >= 10) return;
        int x = enemy.x + DX[enemy.direction];
        int y = enemy.y + DY[enemy.direction];
        if (inside(x, y)) shots.add(new Shot(x, y, enemy.direction, true));
    }

    private void loseLife() {
        lives--;
        if (lives <= 0) {
            endGame();
            return;
        }
        playerX = columns / 2;
        playerY = rows - 3;
        playerDirection = UP;
        invulnerableTicks = 10;
    }

    private void movePlayer(int direction) {
        playerDirection = direction;
        int nextX = playerX + DX[direction];
        int nextY = playerY + DY[direction];
        if (!inside(nextX, nextY) || terrain[nextY][nextX] != 0 || isTankAt(nextX, nextY)) {
            refreshBoard();
            return;
        }
        playerX = nextX;
        playerY = nextY;
        refreshBoard();
    }

    private boolean inside(int x, int y) {
        return x >= 0 && x < columns && y >= 0 && y < rows;
    }

    @Override
    protected long getTickDelay() {
        return Math.max(135, 330 - (level - 1L) * 12L);
    }

    @Override
    protected int getPointsPerLevel() {
        return 500;
    }

    @Override
    protected void onMoveLeft() { movePlayer(LEFT); }
    @Override
    protected void onMoveRight() { movePlayer(RIGHT); }
    @Override
    protected void onMoveUp() { movePlayer(UP); }
    @Override
    protected void onMoveDown() { movePlayer(DOWN); }
    @Override
    protected void onAction() { firePlayerShot(); }
    @Override
    protected void onActionHeld(boolean enabled) { firing = enabled; }
    @Override
    protected void onTap(float x, float width) { firePlayerShot(); }

    @Override
    protected void onSaveGameState(android.os.Bundle outState) {
        outState.putInt("tank_state_version", 2);
        outState.putIntArray("tank_terrain", flattenTerrain());
        outState.putIntArray("tank_enemies", flattenTanks());
        outState.putIntArray("tank_shots", flattenShots());
        outState.putInt("tank_player_x", playerX);
        outState.putInt("tank_player_y", playerY);
        outState.putInt("tank_player_direction", playerDirection);
        outState.putInt("tank_lives", lives);
        outState.putInt("tank_fire_cooldown", fireCooldown);
        outState.putInt("tank_spawn_cooldown", spawnCooldown);
        outState.putInt("tank_invulnerable_ticks", invulnerableTicks);
        outState.putInt("tank_defeated_enemies", defeatedEnemies);
    }

    @Override
    protected void onRestoreGameState(android.os.Bundle state) {
        columns = 13;
        rows = 17;
        if (state.getInt("tank_state_version", 0) != 2) {
            terrain = createTerrain();
            enemies.clear();
            shots.clear();
            playerX = columns / 2;
            playerY = rows - 3;
            playerDirection = UP;
            lives = 3;
            fireCooldown = 0;
            spawnCooldown = 4;
            invulnerableTicks = 0;
            defeatedEnemies = 0;
            firing = false;
            return;
        }
        terrain = inflateTerrain(state.getIntArray("tank_terrain"));
        if (terrain == null) terrain = createTerrain();
        enemies.clear();
        shots.clear();
        restoreTanks(state.getIntArray("tank_enemies"));
        restoreShots(state.getIntArray("tank_shots"));
        playerX = clamp(state.getInt("tank_player_x", columns / 2), 0, columns - 1);
        playerY = clamp(state.getInt("tank_player_y", rows - 3), 0, rows - 2);
        playerDirection = clamp(state.getInt("tank_player_direction", UP), 0, 3);
        lives = clamp(state.getInt("tank_lives", 3), 0, 3);
        fireCooldown = Math.max(0, state.getInt("tank_fire_cooldown", 0));
        spawnCooldown = Math.max(1, state.getInt("tank_spawn_cooldown", 12));
        invulnerableTicks = Math.max(0, state.getInt("tank_invulnerable_ticks", 0));
        defeatedEnemies = Math.max(0, state.getInt("tank_defeated_enemies", 0));
        firing = false;
    }

    private int[] flattenTerrain() {
        int[] values = new int[rows * columns];
        for (int y = 0; y < rows; y++) {
            System.arraycopy(terrain[y], 0, values, y * columns, columns);
        }
        return values;
    }

    private int[][] inflateTerrain(int[] values) {
        if (values == null || values.length != rows * columns) return null;
        int[][] result = new int[rows][columns];
        for (int y = 0; y < rows; y++) {
            System.arraycopy(values, y * columns, result[y], 0, columns);
        }
        return result;
    }

    private int[] flattenTanks() {
        int[] values = new int[enemies.size() * 3];
        for (int i = 0; i < enemies.size(); i++) {
            Tank tank = enemies.get(i);
            values[i * 3] = tank.x;
            values[i * 3 + 1] = tank.y;
            values[i * 3 + 2] = tank.direction;
        }
        return values;
    }

    private void restoreTanks(int[] values) {
        if (values == null) return;
        for (int i = 0; i + 2 < values.length; i += 3) {
            int x = values[i];
            int y = values[i + 1];
            int direction = values[i + 2];
            if (inside(x, y) && direction >= 0 && direction < 4) enemies.add(new Tank(x, y, direction));
        }
    }

    private int[] flattenShots() {
        int[] values = new int[shots.size() * 4];
        for (int i = 0; i < shots.size(); i++) {
            Shot shot = shots.get(i);
            values[i * 4] = shot.x;
            values[i * 4 + 1] = shot.y;
            values[i * 4 + 2] = shot.direction;
            values[i * 4 + 3] = shot.enemy ? 1 : 0;
        }
        return values;
    }

    private void restoreShots(int[] values) {
        if (values == null) return;
        for (int i = 0; i + 3 < values.length; i += 4) {
            int x = values[i];
            int y = values[i + 1];
            int direction = values[i + 2];
            if (inside(x, y) && direction >= 0 && direction < 4) {
                shots.add(new Shot(x, y, direction, values[i + 3] != 0));
            }
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    @Override
    protected void onDrawGame(Canvas canvas, float left, float top, float cell) {
        drawTerrain(canvas, left, top, cell);
        for (Tank enemy : enemies) {
            drawTankSprite(canvas, left, top, cell, enemy.x, enemy.y, colorSecondary, enemy.direction);
        }
        for (Shot shot : shots) drawShot(canvas, left, top, cell, shot);
        if (invulnerableTicks == 0 || ticks % 2 == 0) {
            drawTankSprite(canvas, left, top, cell, playerX, playerY, colorAccent, playerDirection);
        }
        drawLives(canvas, left, top, cell);
    }

    private void drawTerrain(Canvas canvas, float left, float top, float cell) {
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < columns; x++) {
                int tile = terrain[y][x];
                if (tile == 0) continue;
                float x1 = left + x * cell;
                float y1 = top + y * cell;
                if (tile == 1) {
                    paint.setStyle(android.graphics.Paint.Style.FILL);
                    paint.setColor(withThemeAlpha(colorSecondary, 205));
                    canvas.drawRect(x1 + cell * .06f, y1 + cell * .06f,
                            x1 + cell * .94f, y1 + cell * .94f, paint);
                    paint.setColor(withThemeAlpha(colorBackground, 145));
                    canvas.drawRect(x1 + cell * .12f, y1 + cell * .42f,
                            x1 + cell * .88f, y1 + cell * .52f, paint);
                    canvas.drawRect(x1 + cell * .44f, y1 + cell * .1f,
                            x1 + cell * .54f, y1 + cell * .42f, paint);
                    canvas.drawRect(x1 + cell * .3f, y1 + cell * .53f,
                            x1 + cell * .4f, y1 + cell * .9f, paint);
                } else if (tile == 2) {
                    paint.setStyle(android.graphics.Paint.Style.FILL);
                    paint.setColor(withThemeAlpha(colorPrimary, 230));
                    canvas.drawRect(x1 + cell * .08f, y1 + cell * .08f,
                            x1 + cell * .92f, y1 + cell * .92f, paint);
                    paint.setColor(withThemeAlpha(colorBackground, 80));
                    canvas.drawRect(x1 + cell * .22f, y1 + cell * .22f,
                            x1 + cell * .78f, y1 + cell * .78f, paint);
                    paint.setStyle(android.graphics.Paint.Style.STROKE);
                    paint.setStrokeWidth(Math.max(1f, cell * .06f));
                    paint.setColor(withThemeAlpha(colorSecondary, 210));
                    canvas.drawRect(x1 + cell * .12f, y1 + cell * .12f,
                            x1 + cell * .88f, y1 + cell * .88f, paint);
                } else if (tile == 3) {
                    paint.setStyle(android.graphics.Paint.Style.FILL);
                    paint.setColor(withThemeAlpha(colorAccent, 235));
                    canvas.drawRect(x1 + cell * .12f, y1 + cell * .12f,
                            x1 + cell * .88f, y1 + cell * .88f, paint);
                    paint.setColor(withThemeAlpha(colorPrimary, 245));
                    canvas.drawRect(x1 + cell * .3f, y1 + cell * .24f,
                            x1 + cell * .7f, y1 + cell * .76f, paint);
                    paint.setColor(withThemeAlpha(colorBackground, 230));
                    canvas.drawRect(x1 + cell * .42f, y1 + cell * .39f,
                            x1 + cell * .58f, y1 + cell * .56f, paint);
                }
            }
        }
    }

    private void drawShot(Canvas canvas, float left, float top, float cell, Shot shot) {
        float cx = left + (shot.x + .5f) * cell;
        float cy = top + (shot.y + .5f) * cell;
        float half = cell * .12f;
        paint.setStyle(android.graphics.Paint.Style.FILL);
        paint.setColor(shot.enemy ? colorSecondary : colorAccent);
        canvas.drawRect(cx - half, cy - half, cx + half, cy + half, paint);
        paint.setColor(withThemeAlpha(colorPrimary, 240));
        canvas.drawRect(cx - half * .5f, cy - half * .5f,
                cx + half * .5f, cy + half * .5f, paint);
    }

    private void drawLives(Canvas canvas, float left, float top, float cell) {
        paint.setStyle(android.graphics.Paint.Style.FILL);
        paint.setColor(withThemeAlpha(colorPrimary, 190));
        paint.setTextSize(Math.max(dp(8f), cell * .42f));
        paint.setTextAlign(android.graphics.Paint.Align.LEFT);
        canvas.drawText("×" + lives, left + cell * .2f, top + cell * .68f, paint);
    }
}
