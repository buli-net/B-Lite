package wallet.games;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

/** Renders the next Tetris piece using the same cell size and board styling as the playfield. */
public final class TetrisNextPieceView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF boardBounds = new RectF();
    private int[][] piece;
    private float blockSize;
    private int colorPrimary;
    private int colorSecondary;
    private int colorAccent;

    public TetrisNextPieceView(Context context) {
        super(context);
        initialize();
    }

    public TetrisNextPieceView(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public TetrisNextPieceView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    private void initialize() {
        blockSize = dp(12f);
        setWillNotDraw(false);
    }

    public void setPiece(int[][] nextPiece) {
        if (samePiece(piece, nextPiece)) return;
        if (nextPiece == null) {
            piece = null;
        } else {
            piece = new int[nextPiece.length][];
            for (int i = 0; i < nextPiece.length; i++) {
                piece[i] = nextPiece[i].clone();
            }
        }
        invalidate();
    }

    public void setBlockSize(float size) {
        if (size <= 0f || Math.abs(blockSize - size) < 0.25f) return;
        blockSize = size;
        requestLayout();
        invalidate();
    }

    private static boolean samePiece(int[][] first, int[][] second) {
        if (first == second) return true;
        if (first == null || second == null || first.length != second.length) return false;
        for (int row = 0; row < first.length; row++) {
            if (first[row].length != second[row].length) return false;
            for (int column = 0; column < first[row].length; column++) {
                if (first[row][column] != second[row][column]) return false;
            }
        }
        return true;
    }

    private void resolveThemeColors() {
        colorPrimary = resolveThemeColor(android.R.attr.textColorPrimary);
        colorSecondary = resolveThemeColor(android.R.attr.textColorSecondary);
        colorAccent = resolveThemeColor(android.R.attr.colorAccent);
    }

    private int resolveThemeColor(int attribute) {
        TypedValue value = new TypedValue();
        if (getContext().getTheme().resolveAttribute(attribute, value, true)) {
            if (value.resourceId != 0) {
                try {
                    ColorStateList colors = getResources().getColorStateList(
                            value.resourceId, getContext().getTheme());
                    return colors.getDefaultColor();
                } catch (RuntimeException ignored) {
                    // Fall through to the resolved color value.
                }
            }
            if (value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                    && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                return value.data;
            }
        }
        return android.graphics.Color.TRANSPARENT;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredSize = Math.round(blockSize * 4f + dp(10f));
        int measuredWidth = resolveSize(Math.max(desiredSize, getSuggestedMinimumWidth()), widthMeasureSpec);
        int measuredHeight = resolveSize(Math.max(desiredSize, getSuggestedMinimumHeight()), heightMeasureSpec);
        setMeasuredDimension(measuredWidth, measuredHeight);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        resolveThemeColors();

        float boardSize = blockSize * 4f;
        float left = (getWidth() - boardSize) / 2f;
        float top = (getHeight() - boardSize) / 2f;
        boardBounds.set(
                left - dp(5f), top - dp(5f),
                left + boardSize + dp(5f), top + boardSize + dp(5f));

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(colorPrimary, 18));
        canvas.drawRoundRect(boardBounds, dp(2f), dp(2f), paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(withAlpha(colorSecondary, 100));
        canvas.drawRoundRect(boardBounds, dp(2f), dp(2f), paint);

        paint.setStrokeWidth(1f);
        paint.setColor(withAlpha(colorSecondary, 55));
        for (int index = 0; index <= 4; index++) {
            float offset = index * blockSize;
            canvas.drawLine(left + offset, top, left + offset, top + boardSize, paint);
            canvas.drawLine(left, top + offset, left + boardSize, top + offset, paint);
        }

        if (piece == null) return;

        // Find the occupied bounds rather than assuming the piece already uses the
        // preview's full 4x4 area. Place it in the nearest centered cell position.
        // Offsets are whole cells only: the piece can never drift half a cell away
        // from the faint preview grid.
        int minRow = 4;
        int minColumn = 4;
        int maxRow = -1;
        int maxColumn = -1;
        for (int row = 0; row < 4; row++) {
            for (int column = 0; column < 4; column++) {
                if (piece[row][column] == 0) continue;
                minRow = Math.min(minRow, row);
                minColumn = Math.min(minColumn, column);
                maxRow = Math.max(maxRow, row);
                maxColumn = Math.max(maxColumn, column);
            }
        }
        if (maxRow < minRow || maxColumn < minColumn) return;

        int pieceWidth = maxColumn - minColumn + 1;
        int pieceHeight = maxRow - minRow + 1;
        int centeredColumn = Math.round((4f - pieceWidth) / 2f);
        int centeredRow = Math.round((4f - pieceHeight) / 2f);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorAccent);
        float inset = Math.max(1f, blockSize * 0.08f);
        float radius = Math.max(1f, blockSize * 0.12f);
        for (int row = minRow; row <= maxRow; row++) {
            for (int column = minColumn; column <= maxColumn; column++) {
                if (piece[row][column] == 0) continue;
                int previewColumn = centeredColumn + column - minColumn;
                int previewRow = centeredRow + row - minRow;
                float x = left + previewColumn * blockSize + inset;
                float y = top + previewRow * blockSize + inset;
                float size = blockSize - inset * 2f;
                canvas.drawRoundRect(x, y, x + size, y + size, radius, radius, paint);
            }
        }
    }

    private int withAlpha(int color, int alpha) {
        return android.graphics.Color.argb(
                Math.max(0, Math.min(255, alpha)),
                android.graphics.Color.red(color),
                android.graphics.Color.green(color),
                android.graphics.Color.blue(color));
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
