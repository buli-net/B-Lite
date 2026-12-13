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
        setContentDescription(getContext().getString(
                wallet.main.R.string.arcade_next_piece_accessibility));
    }

    /** Largest board-cell size that fits the four-by-four preview including its border. */
    public float getMaximumBlockSize() {
        if (getWidth() <= 0 || getHeight() <= 0) return 0f;
        float availableWidth = Math.max(0f,
                getWidth() - getPaddingLeft() - getPaddingRight() - dp(10f));
        float availableHeight = Math.max(0f,
                getHeight() - getPaddingTop() - getPaddingBottom() - dp(10f));
        return Math.min(availableWidth, availableHeight) / 4f;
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
        float maximum = getMaximumBlockSize();
        blockSize = maximum > 0f ? Math.min(size, maximum) : size;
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
        int desiredWidth = Math.round(blockSize * 4f + dp(10f))
                + getPaddingLeft() + getPaddingRight();
        int desiredHeight = Math.round(blockSize * 4f + dp(10f))
                + getPaddingTop() + getPaddingBottom();
        int measuredWidth = resolveSize(
                Math.max(desiredWidth, getSuggestedMinimumWidth()), widthMeasureSpec);
        int measuredHeight = resolveSize(
                Math.max(desiredHeight, getSuggestedMinimumHeight()), heightMeasureSpec);
        setMeasuredDimension(measuredWidth, measuredHeight);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        resolveThemeColors();

        float contentWidth = Math.max(0f,
                getWidth() - getPaddingLeft() - getPaddingRight());
        float contentHeight = Math.max(0f,
                getHeight() - getPaddingTop() - getPaddingBottom());
        float maximumBoardSize = Math.max(0f, Math.min(contentWidth, contentHeight) - dp(10f));
        float effectiveBlockSize = Math.min(blockSize, maximumBoardSize / 4f);
        if (effectiveBlockSize <= 0f) return;
        float boardSize = effectiveBlockSize * 4f;
        float left = getPaddingLeft() + (contentWidth - boardSize) / 2f;
        float top = getPaddingTop() + (contentHeight - boardSize) / 2f;
        RectF boardRect = new RectF(
                left - dp(5f), top - dp(5f),
                left + boardSize + dp(5f), top + boardSize + dp(5f));

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(colorPrimary, 18));
        canvas.drawRoundRect(boardRect, dp(2f), dp(2f), paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(withAlpha(colorSecondary, 100));
        canvas.drawRoundRect(boardRect, dp(2f), dp(2f), paint);

        paint.setStrokeWidth(1f);
        paint.setColor(withAlpha(colorSecondary, 55));
        for (int index = 0; index <= 4; index++) {
            float offset = index * effectiveBlockSize;
            canvas.drawLine(left + offset, top, left + offset, top + boardSize, paint);
            canvas.drawLine(left, top + offset, left + boardSize, top + offset, paint);
        }

        if (piece == null) return;

        // Center the occupied shape inside the four-by-four preview grid.
        // Piece matrices can contain empty rows/columns above or to the left
        // of the actual blocks, so center the occupied bounds rather than the
        // original matrix origin.
        int minRow = 4;
        int maxRow = -1;
        int minColumn = 4;
        int maxColumn = -1;
        for (int row = 0; row < 4; row++) {
            for (int column = 0; column < 4; column++) {
                if (piece[row][column] == 0) continue;
                minRow = Math.min(minRow, row);
                maxRow = Math.max(maxRow, row);
                minColumn = Math.min(minColumn, column);
                maxColumn = Math.max(maxColumn, column);
            }
        }
        if (maxRow < minRow || maxColumn < minColumn) return;

        int shapeColumns = maxColumn - minColumn + 1;
        int shapeRows = maxRow - minRow + 1;

        // Keep every preview block snapped to the same four-by-four cell grid
        // as the dim background. Fractional half-cell offsets make blocks
        // cross the background grid lines and visually shift the preview.
        // When the remaining space is odd, the spare cell stays on the
        // right/bottom for a stable, near-centered placement.
        int offsetX = (4 - shapeColumns) / 2 - minColumn;
        int offsetY = (4 - shapeRows) / 2 - minRow;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorAccent);
        float inset = Math.max(1f, effectiveBlockSize * 0.08f);
        float radius = Math.max(1f, effectiveBlockSize * 0.12f);
        for (int row = 0; row < 4; row++) {
            for (int column = 0; column < 4; column++) {
                if (piece[row][column] == 0) continue;
                float x = left + (column + offsetX) * effectiveBlockSize + inset;
                float y = top + (row + offsetY) * effectiveBlockSize + inset;
                float size = effectiveBlockSize - inset * 2f;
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
