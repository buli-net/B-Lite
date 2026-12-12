package wallet.games;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Point;
import android.util.AttributeSet;

import java.util.ArrayList;
import java.util.List;

/** Snake movement, collision, food and speed progression. */
public final class SnakeGameView extends ArcadeGameView {
    private final List<Point> snake = new ArrayList<>();
    private final Point food = new Point();
    private int directionX = 1;
    private int directionY;
    private boolean boost;

    public SnakeGameView(Context context) {
        super(context);
    }
    public SnakeGameView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public SnakeGameView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onInitializeGame() {
        columns = 18;
        rows = 24;
        snake.clear();
        int cx = columns / 2;
        int cy = rows / 2;
        snake.add(new Point(cx, cy));
        snake.add(new Point(cx - 1, cy));
        snake.add(new Point(cx - 2, cy));
        directionX = 1;
        directionY = 0;
        boost = false;
        placeFood();
    }

    @Override
    protected void onGameTick() {
        if (snake.isEmpty()) return;
        Point head = snake.get(0);
        Point next = new Point(head.x + directionX, head.y + directionY);
        if (next.x < 0 || next.x >= columns || next.y < 0 || next.y >= rows) {
            endGame();
            return;
        }
        for (int i = 0; i < snake.size() - 1; i++) {
            Point part = snake.get(i);
            if (part.x == next.x && part.y == next.y) {
                endGame();
                return;
            }
        }
        snake.add(0, next);
        if (next.x == food.x && next.y == food.y) {
            addScore(10);
            placeFood();
        } else {
            snake.remove(snake.size() - 1);
        }
    }

    @Override
    protected long getTickDelay() {
        return Math.max(120, 520 - (level - 1L) * 24L - (boost ? 170 : 0));
    }

    @Override
    protected int getPointsPerLevel() {
        return 500;
    }

    @Override
    protected void onMoveLeft() {
        setDirection(-1, 0);
    }
    @Override
    protected void onMoveRight() {
        setDirection(1, 0);
    }
    @Override
    protected void onMoveUp() {
        setDirection(0, -1);
    }
    @Override
    protected void onMoveDown() {
        setDirection(0, 1);
    }
    @Override
    protected void onAction() { }

    @Override
    protected void onBoostChanged(boolean enabled) {
        boost = enabled;
    }

    private void setDirection(int dx, int dy) {
        if (snake.size() > 1 && directionX == -dx && directionY == -dy) return;
        directionX = dx;
        directionY = dy;
    }

    private void placeFood() {
        for (int tries = 0; tries < 200; tries++) {
            int x = random.nextInt(columns);
            int y = random.nextInt(rows);
            boolean occupied = false;
            for (Point part : snake) {
                if (part.x == x && part.y == y) {
                    occupied = true;
                    break;
                }
            }
            if (!occupied) {
                food.set(x, y);
                return;
            }
        }
        food.set(random.nextInt(columns), random.nextInt(rows));
    }


    @Override
    protected void onSaveGameState(android.os.Bundle outState) {
        int[] positions = new int[snake.size() * 2];
        for (int i = 0; i < snake.size(); i++) {
            positions[i * 2] = snake.get(i).x;
            positions[i * 2 + 1] = snake.get(i).y;
        }
        outState.putIntArray("snake_positions", positions);
        outState.putInt("snake_food_x", food.x);
        outState.putInt("snake_food_y", food.y);
        outState.putInt("snake_direction_x", directionX);
        outState.putInt("snake_direction_y", directionY);
    }

    @Override
    protected void onRestoreGameState(android.os.Bundle state) {
        columns = 18;
        rows = 24;
        snake.clear();
        int[] positions = state.getIntArray("snake_positions");
        if (positions != null) {
            for (int i = 0; i + 1 < positions.length; i += 2) snake.add(new Point(positions[i], positions[i + 1]));
        }
        food.set(state.getInt("snake_food_x", columns / 2), state.getInt("snake_food_y", rows / 2));
        directionX = state.getInt("snake_direction_x", 1);
        directionY = state.getInt("snake_direction_y", 0);
        boost = false;
    }

    @Override
    protected void onDrawGame(Canvas canvas, float left, float top, float cell) {
        // Pixel fruit: a square berry with a two-pixel leaf.
        float fx = left + (food.x + .5f) * cell;
        float fy = top + (food.y + .5f) * cell;
        paint.setStyle(android.graphics.Paint.Style.FILL);
        paint.setColor(withThemeAlpha(colorSecondary, 235));
        canvas.drawRect(fx - cell * .27f, fy - cell * .27f,
                fx + cell * .27f, fy + cell * .27f, paint);
        paint.setColor(withThemeAlpha(colorAccent, 230));
        canvas.drawRect(fx - cell * .08f, fy - cell * .39f,
                fx + cell * .08f, fy - cell * .22f, paint);
        for (int i = snake.size() - 1; i >= 0; i--) {
            Point part = snake.get(i);
            drawPixelSnakeSegment(canvas, left, top, cell, part.x, part.y,
                    i == 0 ? colorAccent : colorSecondary, i == 0,
                    directionX, directionY);
        }
    }
}
