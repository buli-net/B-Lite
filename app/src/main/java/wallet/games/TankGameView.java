package wallet.games;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Point;
import android.graphics.RectF;
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.List;

/** Tank movement, enemy waves and shooting rules. */
public final class TankGameView extends ArcadeGameView {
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
        columns = 11;
        rows = 16;
        enemies.clear();
        bullets.clear();
        playerX = columns / 2;
        playerY = rows - 2;
    }

    @Override
    protected void onGameTick() {
        for (int i = enemies.size() - 1; i >= 0; i--) {
            Point enemy = enemies.get(i);
            if (enemy.y < 0) {
                enemy.y++;
                continue;
            }
            enemy.y++;
            if (enemy.y >= playerY - 1 && enemy.x == playerX) {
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
                if (enemy.x == bullet.x && enemy.y == bullet.y) {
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
            int x = 1 + random.nextInt(columns - 2);
            boolean occupied = false;
            for (Point enemy : enemies) {
                if (enemy.x == x && enemy.y < 3) occupied = true;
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
        playerX = Math.max(1, playerX - 1);
    }

    @Override
    protected void onMoveRight() {
        playerX = Math.min(columns - 2, playerX + 1);
    }

    @Override
    protected void onMoveUp() {
        playerY = Math.max(rows / 2, playerY - 1);
    }

    @Override
    protected void onMoveDown() {
        playerY = Math.min(rows - 2, playerY + 1);
    }

    @Override
    protected void onAction() {
        fire();
    }

    @Override
    protected void onTap(float x, float width) {
        fire();
        refreshBoard();
    }

    private void fire() {
        if (bullets.size() < 4) bullets.add(new Point(playerX, playerY - 1));
    }

    @Override
    protected void onSaveGameState(android.os.Bundle outState) {
        outState.putIntArray("tank_enemies", flattenPoints(enemies));
        outState.putIntArray("tank_bullets", flattenPoints(bullets));
        outState.putInt("tank_player_x", playerX);
        outState.putInt("tank_player_y", playerY);
    }

    @Override
    protected void onRestoreGameState(android.os.Bundle state) {
        columns = 11;
        rows = 16;
        enemies.clear();
        bullets.clear();
        restorePoints(enemies, state.getIntArray("tank_enemies"), columns, rows + 2);
        restorePoints(bullets, state.getIntArray("tank_bullets"), columns, rows);
        playerX = Math.max(1, Math.min(columns - 2,
                state.getInt("tank_player_x", columns / 2)));
        playerY = Math.max(rows / 2, Math.min(rows - 2,
                state.getInt("tank_player_y", rows - 2)));
    }

    private static int[] flattenPoints(List<Point> points) {
        int[] result = new int[points.size() * 2];
        for (int i = 0; i < points.size(); i++) {
            result[i * 2] = points.get(i).x;
            result[i * 2 + 1] = points.get(i).y;
        }
        return result;
    }

    private static void restorePoints(List<Point> target, int[] positions,
                                      int maxColumns, int maxRows) {
        if (positions == null) return;
        for (int i = 0; i + 1 < positions.length; i += 2) {
            int x = positions[i];
            int y = positions[i + 1];
            if (x >= 0 && x < maxColumns && y >= -1 && y < maxRows) {
                target.add(new Point(x, y));
            }
        }
    }

    @Override
    protected void onDrawBoardBackground(Canvas canvas, RectF boardRect,
                                         float left, float top, float cell) {
        float right = left + columns * cell;
        float bottom = top + rows * cell;
        int field = blendThemeColors(colorBackground, colorPrimary, 0.88f);
        int tileA = blendThemeColors(colorSecondary, field, 0.12f);
        int tileB = blendThemeColors(colorPrimary, field, 0.07f);
        int detail = blendThemeColors(colorSecondary, field, 0.24f);

        paint.setStyle(android.graphics.Paint.Style.FILL);
        paint.setColor(field);
        canvas.drawRoundRect(boardRect, dp(2f), dp(2f), paint);

        // A subtle square ground pattern gives the battlefield a classic cartridge-game texture.
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                if (((row + column) & 1) == 0) {
                    paint.setColor(withThemeAlpha(tileA, 78));
                } else {
                    paint.setColor(withThemeAlpha(tileB, 60));
                }
                float x1 = left + column * cell;
                float y1 = top + row * cell;
                canvas.drawRect(x1, y1, x1 + cell, y1 + cell, paint);
            }
        }

        // Sparse pixel tufts break up the repeating tiles while keeping the arena readable.
        paint.setColor(withThemeAlpha(detail, 95));
        float pixel = Math.max(1f, cell * 0.075f);
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                int pattern = (row * 17 + column * 11) % 13;
                if (pattern == 0 || pattern == 5) {
                    float x = left + (column + 0.28f) * cell;
                    float y = top + (row + 0.30f + (pattern == 5 ? 0.24f : 0f)) * cell;
                    canvas.drawRect(x, y, x + pixel * 2f, y + pixel, paint);
                    canvas.drawRect(x + pixel, y + pixel, x + pixel * 2f,
                            y + pixel * 2f, paint);
                }
            }
        }

        // Double perimeter and corner blocks visually frame the battle arena.
        paint.setColor(withThemeAlpha(colorPrimary, 155));
        float border = Math.max(1f, cell * 0.075f);
        canvas.drawRect(left, top, right, top + border, paint);
        canvas.drawRect(left, bottom - border, right, bottom, paint);
        canvas.drawRect(left, top, left + border, bottom, paint);
        canvas.drawRect(right - border, top, right, bottom, paint);
        paint.setColor(withThemeAlpha(colorSecondary, 145));
        float corner = cell * 0.32f;
        for (int x = 0; x < 4; x++) {
            float y = x * (rows - 1) * cell / 3f;
            canvas.drawRect(left + border, top + y, left + border + corner,
                    top + y + border, paint);
            canvas.drawRect(right - border - corner, top + y, right - border,
                    top + y + border, paint);
        }
    }

    @Override
    protected boolean shouldDrawBoardGrid() {
        return false;
    }

    @Override
    protected void onDrawGame(Canvas canvas, float left, float top, float cell) {
        for (Point enemy : enemies) {
            drawTankSprite(canvas, left, top, cell, enemy.x, enemy.y,
                    colorSecondary, true);
        }
        for (Point bullet : bullets) drawShellSprite(canvas, left, top, cell, bullet.x, bullet.y);
        drawTankSprite(canvas, left, top, cell, playerX, playerY, colorAccent, false);
    }

    /** Top-down pixel tank with parallel tracks, armored hull, turret and directional cannon. */
    private void drawTankSprite(Canvas canvas, float left, float top, float cell,
                                int column, int row, int bodyColor, boolean facingDown) {
        float centerX = left + (column + 0.5f) * cell;
        float centerY = top + Math.min(row + 0.67f, rows - 0.67f) * cell;
        int outline = colorPrimary;
        int track = blendThemeColors(colorPrimary, colorBackground, 0.78f);
        int trackMark = blendThemeColors(colorSecondary, colorBackground, 0.38f);
        int hullShade = blendThemeColors(bodyColor, colorBackground, 0.76f);
        int hullLight = blendThemeColors(bodyColor, colorPrimary, 0.68f);
        int turretColor = blendThemeColors(bodyColor, colorPrimary, 0.86f);

        boolean oldAntiAlias = paint.isAntiAlias();
        paint.setAntiAlias(false);
        int save = canvas.save();
        canvas.translate(centerX, centerY);
        if (facingDown) canvas.scale(1f, -1f);

        paint.setStyle(android.graphics.Paint.Style.FILL);

        // Cannon is drawn first so it appears to emerge from the turret.
        paint.setColor(outline);
        canvas.drawRect(-cell * 0.105f, -cell * 0.67f,
                cell * 0.105f, cell * 0.12f, paint);
        paint.setColor(hullLight);
        canvas.drawRect(-cell * 0.055f, -cell * 0.64f,
                cell * 0.055f, cell * 0.10f, paint);
        paint.setColor(outline);
        canvas.drawRect(-cell * 0.15f, -cell * 0.66f,
                cell * 0.15f, -cell * 0.48f, paint);

        // Left and right track belts are the defining tank silhouette.
        paint.setColor(outline);
        canvas.drawRect(-cell * 0.48f, -cell * 0.47f,
                -cell * 0.24f, cell * 0.47f, paint);
        canvas.drawRect(cell * 0.24f, -cell * 0.47f,
                cell * 0.48f, cell * 0.47f, paint);
        paint.setColor(track);
        canvas.drawRect(-cell * 0.445f, -cell * 0.43f,
                -cell * 0.275f, cell * 0.43f, paint);
        canvas.drawRect(cell * 0.275f, -cell * 0.43f,
                cell * 0.445f, cell * 0.43f, paint);
        paint.setColor(trackMark);
        for (int tread = 0; tread < 5; tread++) {
            float y = -cell * 0.35f + tread * cell * 0.175f;
            canvas.drawRect(-cell * 0.445f, y, -cell * 0.275f,
                    y + cell * 0.055f, paint);
            canvas.drawRect(cell * 0.275f, y, cell * 0.445f,
                    y + cell * 0.055f, paint);
        }

        // Armored hull.
        paint.setColor(outline);
        canvas.drawRect(-cell * 0.285f, -cell * 0.43f,
                cell * 0.285f, cell * 0.43f, paint);
        paint.setColor(bodyColor);
        canvas.drawRect(-cell * 0.235f, -cell * 0.38f,
                cell * 0.235f, cell * 0.38f, paint);
        paint.setColor(hullShade);
        canvas.drawRect(-cell * 0.19f, -cell * 0.30f,
                -cell * 0.10f, cell * 0.29f, paint);
        paint.setColor(hullLight);
        canvas.drawRect(cell * 0.115f, -cell * 0.31f,
                cell * 0.18f, cell * 0.30f, paint);

        // Turret and hatch sit above the hull and remain visible at small board sizes.
        paint.setColor(outline);
        canvas.drawRect(-cell * 0.245f, -cell * 0.20f,
                cell * 0.245f, cell * 0.22f, paint);
        paint.setColor(turretColor);
        canvas.drawRect(-cell * 0.19f, -cell * 0.15f,
                cell * 0.19f, cell * 0.17f, paint);
        paint.setColor(hullShade);
        canvas.drawRect(-cell * 0.11f, -cell * 0.09f,
                cell * 0.11f, cell * 0.105f, paint);
        paint.setColor(hullLight);
        canvas.drawRect(-cell * 0.055f, -cell * 0.045f,
                cell * 0.055f, cell * 0.055f, paint);

        canvas.restoreToCount(save);
        paint.setAntiAlias(oldAntiAlias);
    }

    /** Small vertical shell with a pointed nose, rather than a square board tile. */
    private void drawShellSprite(Canvas canvas, float left, float top, float cell,
                                 int column, int row) {
        if (column < 0 || column >= columns || row < 0 || row >= rows) return;
        float centerX = left + (column + 0.5f) * cell;
        float centerY = top + (row + 0.5f) * cell;
        float halfWidth = cell * 0.105f;
        int shell = blendThemeColors(colorAccent, colorPrimary, 0.58f);
        int shellLight = blendThemeColors(shell, colorBackground, 0.72f);

        paint.setStyle(android.graphics.Paint.Style.FILL);
        paint.setColor(withThemeAlpha(shell, 105));
        canvas.drawRect(centerX - halfWidth * 1.8f, centerY - cell * 0.32f,
                centerX + halfWidth * 1.8f, centerY + cell * 0.30f, paint);
        paint.setColor(shell);
        canvas.drawRect(centerX - halfWidth, centerY - cell * 0.20f,
                centerX + halfWidth, centerY + cell * 0.24f, paint);
        canvas.drawRect(centerX - halfWidth * 1.45f, centerY + cell * 0.15f,
                centerX + halfWidth * 1.45f, centerY + cell * 0.25f, paint);
        paint.setColor(shellLight);
        canvas.drawRect(centerX - halfWidth * 0.35f, centerY - cell * 0.14f,
                centerX + halfWidth * 0.35f, centerY + cell * 0.10f, paint);
        canvas.drawRect(centerX - halfWidth * 0.55f, centerY - cell * 0.20f,
                centerX, centerY - cell * 0.29f, paint);
    }
}
