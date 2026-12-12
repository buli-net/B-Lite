package wallet.games;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

/** Compact preview of the next falling tetromino. */
public final class TetrisNextPieceView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int[][] piece;
    private float blockCellSizePx;

    public TetrisNextPieceView(Context context) {
        super(context);
    }

    public TetrisNextPieceView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public TetrisNextPieceView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setCellSizePx(float value) {
        float safeValue = Math.max(0f, value);
        if (Math.abs(blockCellSizePx - safeValue) < 0.25f) return;
        blockCellSizePx = safeValue;
        requestLayout();
        invalidate();
    }

    public void setPiece(int[][] value) {
        if (value == null) {
            piece = null;
        } else {
            piece = new int[value.length][];
            for (int i = 0; i < value.length; i++) piece[i] = value[i].clone();
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int accent = resolveColor(android.R.attr.colorAccent);
        int primary = resolveColor(android.R.attr.textColorPrimary);

        if (piece == null) return;

        int minX = 4;
        int minY = 4;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                if (piece[y][x] == 0) continue;
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
            }
        }
        if (maxX < minX || maxY < minY) return;

        // Match the playfield's cell size exactly. The Activity sizes this view
        // to four board cells high and gives the status column enough width.
        float cell = blockCellSizePx > 0f ? blockCellSizePx
                : Math.min((getWidth() - dp(12)) / (maxX - minX + 1f),
                        (getHeight() - dp(12)) / (maxY - minY + 1f));
        if (cell <= 0f) return;
        float startX = (getWidth() - (maxX - minX + 1) * cell) / 2f;
        float startY = (getHeight() - (maxY - minY + 1) * cell) / 2f;
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                if (piece[y][x] == 0) continue;
                float x1 = startX + (x - minX) * cell;
                float y1 = startY + (y - minY) * cell;
                float outer = cell * .08f;
                float inner = cell * .24f;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(dp(1.2f), cell * .075f));
                paint.setColor(primary);
                canvas.drawRect(x1 + outer, y1 + outer, x1 + cell - outer, y1 + cell - outer, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(accent);
                canvas.drawRect(x1 + inner, y1 + inner, x1 + cell - inner, y1 + cell - inner, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(dp(.65f), cell * .035f));
                paint.setColor(withAlpha(primary, 110));
                canvas.drawRect(x1 + inner, y1 + inner, x1 + cell - inner, y1 + cell - inner, paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private int resolveColor(int attribute) {
        TypedValue value = new TypedValue();
        if (getContext().getTheme().resolveAttribute(attribute, value, true)) {
            if (value.resourceId != 0) {
                try {
                    ColorStateList list = getResources().getColorStateList(value.resourceId, getContext().getTheme());
                    return list.getDefaultColor();
                } catch (RuntimeException ignored) { }
            }
            if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                return value.data;
            }
        }
        return 0;
    }

    private int withAlpha(int color, int alpha) {
        return android.graphics.Color.argb(alpha, android.graphics.Color.red(color),
                android.graphics.Color.green(color), android.graphics.Color.blue(color));
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
