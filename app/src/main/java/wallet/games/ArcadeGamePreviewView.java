package wallet.games;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Color;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

/** Shared four-by-four LCD preview panel for all handheld games. */
public final class ArcadeGamePreviewView extends View {
    private static final int SIZE = 4;
    private static final int[][] TETRIS = {
            {0, 0, 0, 0}, {1, 1, 1, 1}, {0, 0, 0, 0}, {0, 0, 0, 0}
    };
    private static final int[][] SNAKE = {
            {0, 0, 0, 0}, {0, 1, 1, 1}, {0, 0, 0, 0}, {0, 0, 0, 0}
    };
    private static final int[][] RACING = {
            {1, 0, 1, 0}, {1, 1, 1, 0}, {1, 0, 1, 0}, {0, 0, 0, 0}
    };
    private static final int[][] TANK = {
            {0, 1, 0, 0}, {1, 1, 1, 0}, {1, 1, 1, 0}, {0, 1, 0, 0}
    };

    private final Paint paint = new Paint();
    private String game = ArcadeGameView.GAME_TETRIS;
    private int primary;
    private int secondary;

    public ArcadeGamePreviewView(Context context, AttributeSet attrs) {
        super(context, attrs);
        resolveColors();
    }

    public void setGame(String gameKey) {
        game = gameKey;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        resolveColors();
        float density = getResources().getDisplayMetrics().density;
        float cell = Math.min((getWidth() - 8 * density) / SIZE, (getHeight() - 8 * density) / SIZE);
        if (cell <= 0) return;
        float left = (getWidth() - cell * SIZE) / 2f;
        float top = (getHeight() - cell * SIZE) / 2f;
        int[][] pattern = patternForGame();
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                float gap = Math.max(density, cell * 0.08f);
                float x1 = left + x * cell + gap;
                float y1 = top + y * cell + gap;
                float x2 = left + (x + 1) * cell - gap;
                float y2 = top + (y + 1) * cell - gap;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(primary, 8));
                canvas.drawRect(x1, y1, x2, y2, paint);
                if (pattern[y][x] == 0) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(density);
                    paint.setColor(withAlpha(secondary, 68));
                    canvas.drawRect(x1, y1, x2, y2, paint);
                    float inset = Math.max(2 * density, cell * 0.16f);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(withAlpha(secondary, 16));
                    canvas.drawRect(x1 + inset, y1 + inset, x2 - inset, y2 - inset, paint);
                } else {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(Math.max(density, cell * 0.055f));
                    paint.setColor(primary);
                    canvas.drawRect(x1, y1, x2, y2, paint);
                    float inset = Math.max(2 * density, cell * 0.16f);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(primary);
                    canvas.drawRect(x1 + inset, y1 + inset, x2 - inset, y2 - inset, paint);
                }
            }
        }
    }

    private int[][] patternForGame() {
        if (ArcadeGameView.GAME_SNAKE.equals(game)) return SNAKE;
        if (ArcadeGameView.GAME_RACING.equals(game)) return RACING;
        if (ArcadeGameView.GAME_TANK.equals(game)) return TANK;
        return TETRIS;
    }

    private void resolveColors() {
        primary = themeColor(android.R.attr.textColorPrimary);
        secondary = themeColor(android.R.attr.textColorSecondary);
    }

    private int themeColor(int attribute) {
        TypedValue value = new TypedValue();
        if (getContext().getTheme().resolveAttribute(attribute, value, true)) {
            if (value.resourceId != 0) {
                try {
                    ColorStateList colors = getResources().getColorStateList(value.resourceId, getContext().getTheme());
                    return colors.getDefaultColor();
                } catch (RuntimeException ignored) { }
            }
            if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT && value.type <= TypedValue.TYPE_LAST_COLOR_INT) return value.data;
        }
        return Color.BLACK;
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }
}
