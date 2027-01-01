package wallet.games;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;

/** Falling-block puzzle rules and rendering. */
public final class TetrisGameView extends ArcadeGameView {
    private static final int[][][] PIECES = {
            {{0,0,0,0},{1,1,1,1},{0,0,0,0},{0,0,0,0}},
            {{0,1,1,0},{0,1,1,0},{0,0,0,0},{0,0,0,0}},
            {{0,1,0,0},{1,1,1,0},{0,0,0,0},{0,0,0,0}},
            {{0,1,1,0},{1,1,0,0},{0,0,0,0},{0,0,0,0}},
            {{1,1,0,0},{0,1,1,0},{0,0,0,0},{0,0,0,0}},
            {{1,0,0,0},{1,1,1,0},{0,0,0,0},{0,0,0,0}},
            {{0,0,1,0},{1,1,1,0},{0,0,0,0},{0,0,0,0}}
    };

    private int[][] board;
    private int[][] activePiece;
    private int[][] nextPiece;
    // A shuffled bag guarantees every seven-piece set contains all seven tetrominoes.
    private final int[] pieceBag = new int[PIECES.length];
    private int pieceBagIndex = PIECES.length;
    private int pieceX;
    private int pieceY;
    private TetrisNextPieceView nextPieceView;
    private boolean positionGuideEnabled;

    public TetrisGameView(Context context) {
        super(context);
    }
    public TetrisGameView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public TetrisGameView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onInitializeGame() {
        columns = 10;
        rows = 20;
        board = new int[rows][columns];
        activePiece = null;
        pieceBagIndex = PIECES.length;
        nextPiece = randomPiece();
        spawnPiece();
    }

    @Override
    protected void onGameTick() {
        tickFallingPiece();
    }

    @Override
    protected long getTickDelay() {
        return Math.max(190, 720 - (level - 1L) * 30L);
    }

    @Override
    protected int getPointsPerLevel() {
        return 1000;
    }

    @Override
    protected void onMoveLeft() {
        movePiece(-1, 0);
    }
    @Override
    protected void onMoveRight() {
        movePiece(1, 0);
    }
    @Override
    protected void onMoveUp() {
        hardDropPiece();
    }
    @Override
    protected void onMoveDown() {
        dropPieceOne();
    }
    @Override
    protected void onAction() {
        rotatePiece();
    }

    @Override
    protected void onTap(float x, float width) {
        rotatePiece();
    }

    private void tickFallingPiece() {
        if (!movePiece(0, 1)) {
            lockPiece();
            clearLines();
            if (isRunning()) {
                spawnPiece();
                if (collides(activePiece, pieceX, pieceY)) endGame();
            }
        }
    }

    private void spawnPiece() {
        activePiece = copy(nextPiece == null ? randomPiece() : nextPiece);
        nextPiece = randomPiece();
        updateNextPiecePreview();
        pieceX = 3;
        pieceY = -1;
        if (collides(activePiece, pieceX, pieceY)) endGame();
        refreshBoard();
    }

    /**
     * Draws the next tetromino from a shuffled seven-bag and independently chooses
     * one of that tetromino's unique starting orientations.
     */
    private int[][] randomPiece() {
        int pieceType = nextPieceTypeFromBag();
        return randomOrientation(PIECES[pieceType]);
    }

    private int nextPieceTypeFromBag() {
        if (pieceBagIndex >= pieceBag.length) shufflePieceBag();
        return pieceBag[pieceBagIndex++];
    }

    private void shufflePieceBag() {
        for (int i = 0; i < pieceBag.length; i++) pieceBag[i] = i;
        for (int i = pieceBag.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            int value = pieceBag[i];
            pieceBag[i] = pieceBag[j];
            pieceBag[j] = value;
        }
        pieceBagIndex = 0;
    }

    private int[][] randomOrientation(int[][] basePiece) {
        int[][][] uniqueOrientations = new int[4][][];
        int orientationCount = 0;
        int[][] orientation = normalizePiece(basePiece);

        for (int rotation = 0; rotation < 4; rotation++) {
            if (!containsOrientation(uniqueOrientations, orientationCount, orientation)) {
                uniqueOrientations[orientationCount++] = copy(orientation);
            }
            orientation = rotateMatrix(orientation);
        }

        return copy(uniqueOrientations[random.nextInt(orientationCount)]);
    }

    private static boolean containsOrientation(int[][][] orientations, int count, int[][] candidate) {
        for (int i = 0; i < count; i++) {
            if (sameMatrix(orientations[i], candidate)) return true;
        }
        return false;
    }

    private static boolean sameMatrix(int[][] first, int[][] second) {
        for (int row = 0; row < 4; row++) {
            for (int column = 0; column < 4; column++) {
                if (first[row][column] != second[row][column]) return false;
            }
        }
        return true;
    }

    /** Rotates clockwise and recenters the occupied cells in the 4x4 piece matrix. */
    private static int[][] rotateMatrix(int[][] piece) {
        int[][] rotated = new int[4][4];
        for (int row = 0; row < 4; row++) {
            for (int column = 0; column < 4; column++) {
                rotated[column][3 - row] = piece[row][column];
            }
        }
        return normalizePiece(rotated);
    }

    /** Keeps each orientation centered so rotations do not drift across the board. */
    private static int[][] normalizePiece(int[][] piece) {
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

        int[][] normalized = new int[4][4];
        if (maxRow < minRow || maxColumn < minColumn) return normalized;

        int height = maxRow - minRow + 1;
        int width = maxColumn - minColumn + 1;
        int rowOffset = (4 - height) / 2;
        int columnOffset = (4 - width) / 2;
        for (int row = minRow; row <= maxRow; row++) {
            for (int column = minColumn; column <= maxColumn; column++) {
                normalized[rowOffset + row - minRow][columnOffset + column - minColumn] = piece[row][column];
            }
        }
        return normalized;
    }

    /** Enables a translucent landing-position guide beneath the active tetromino. */
    public void setPositionGuideEnabled(boolean enabled) {
        if (positionGuideEnabled == enabled) return;
        positionGuideEnabled = enabled;
        refreshBoard();
    }

    public boolean isPositionGuideEnabled() {
        return positionGuideEnabled;
    }

    public void setNextPieceView(TetrisNextPieceView previewView) {
        nextPieceView = previewView;
        updateNextPiecePreview();
    }

    private void updateNextPiecePreview() {
        if (nextPieceView != null) nextPieceView.setPiece(nextPiece);
    }

    private boolean movePiece(int dx, int dy) {
        if (activePiece == null || collides(activePiece, pieceX + dx, pieceY + dy)) return false;
        pieceX += dx;
        pieceY += dy;
        refreshBoard();
        return true;
    }

    private boolean collides(int[][] piece, int x, int y) {
        if (piece == null) return true;
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                if (piece[r][c] == 0) continue;
                int bx = x + c;
                int by = y + r;
                if (bx < 0 || bx >= columns || by >= rows) return true;
                if (by >= 0 && board[by][bx] != 0) return true;
            }
        }
        return false;
    }

    private void lockPiece() {
        if (activePiece == null) return;
        for (int r = 0; r < 4; r++) {
            for (int c = 0; c < 4; c++) {
                int bx = pieceX + c;
                int by = pieceY + r;
                if (activePiece[r][c] != 0 && by >= 0 && by < rows && bx >= 0 && bx < columns) {
                    board[by][bx] = 1;
                }
            }
        }
    }

    private void clearLines() {
        int cleared = 0;
        for (int r = rows - 1; r >= 0; r--) {
            boolean full = true;
            for (int c = 0; c < columns; c++) {
                if (board[r][c] == 0) {
                    full = false;
                    break;
                }
            }
            if (full) {
                cleared++;
                for (int y = r; y > 0; y--) System.arraycopy(board[y - 1], 0, board[y], 0, columns);
                for (int c = 0; c < columns; c++) board[0][c] = 0;
                r++;
            }
        }
        if (cleared > 0) addScore(cleared * cleared * 100);
    }

    private void rotatePiece() {
        if (!isRunning() || activePiece == null) return;
        int[][] rotated = rotateMatrix(activePiece);

        // Try nearby horizontal offsets when a rotation is blocked by a wall or stack.
        int[] horizontalKicks = {0, -1, 1, -2, 2};
        for (int offset : horizontalKicks) {
            int candidateX = pieceX + offset;
            if (!collides(rotated, candidateX, pieceY)) {
                activePiece = rotated;
                pieceX = candidateX;
                refreshBoard();
                return;
            }
        }
        refreshBoard();
    }

    private void dropPieceOne() {
        if (movePiece(0, 1)) addScore(1);
        else tickFallingPiece();
    }

    private void hardDropPiece() {
        while (movePiece(0, 1)) score += 2;
        tickFallingPiece();
        updateLevelAndNotify();
    }

    private static int[][] copy(int[][] source) {
        int[][] result = new int[source.length][];
        for (int i = 0; i < source.length; i++) result[i] = source[i].clone();
        return result;
    }


    @Override
    protected void onSaveGameState(android.os.Bundle outState) {
        outState.putIntArray("tetris_board", flatten(board, rows, columns));
        outState.putIntArray("tetris_piece", activePiece == null ? null : flatten(activePiece, 4, 4));
        outState.putIntArray("tetris_next_piece", nextPiece == null ? null : flatten(nextPiece, 4, 4));
        outState.putInt("tetris_piece_x", pieceX);
        outState.putInt("tetris_piece_y", pieceY);
        outState.putIntArray("tetris_piece_bag", pieceBag.clone());
        outState.putInt("tetris_piece_bag_index", pieceBagIndex);
        outState.putBoolean("tetris_position_guide_enabled", positionGuideEnabled);
    }

    @Override
    protected void onRestoreGameState(android.os.Bundle state) {
        columns = 10;
        rows = 20;
        board = inflate(state.getIntArray("tetris_board"), rows, columns);
        int[] piece = state.getIntArray("tetris_piece");
        activePiece = piece == null || piece.length != 16 ? null : inflate(piece, 4, 4);
        restorePieceBag(state.getIntArray("tetris_piece_bag"),
                state.getInt("tetris_piece_bag_index", PIECES.length));
        int[] next = state.getIntArray("tetris_next_piece");
        nextPiece = next == null || next.length != 16 ? randomPiece() : inflate(next, 4, 4);
        pieceX = state.getInt("tetris_piece_x", 3);
        pieceY = state.getInt("tetris_piece_y", -1);
        positionGuideEnabled = state.getBoolean("tetris_position_guide_enabled", false);
        updateNextPiecePreview();
    }

    private void restorePieceBag(int[] savedBag, int savedIndex) {
        if (!isValidPieceBag(savedBag)) {
            pieceBagIndex = PIECES.length;
            return;
        }
        System.arraycopy(savedBag, 0, pieceBag, 0, pieceBag.length);
        pieceBagIndex = Math.max(0, Math.min(savedIndex, pieceBag.length));
    }

    private static boolean isValidPieceBag(int[] bag) {
        if (bag == null || bag.length != PIECES.length) return false;
        boolean[] seen = new boolean[PIECES.length];
        for (int value : bag) {
            if (value < 0 || value >= PIECES.length || seen[value]) return false;
            seen[value] = true;
        }
        return true;
    }

    private static int[] flatten(int[][] values, int height, int width) {
        int[] result = new int[height * width];
        for (int y = 0; y < height; y++) System.arraycopy(values[y], 0, result, y * width, width);
        return result;
    }

    private static int[][] inflate(int[] values, int height, int width) {
        int[][] result = new int[height][width];
        if (values != null && values.length == height * width) {
            for (int y = 0; y < height; y++) System.arraycopy(values, y * width, result[y], 0, width);
        }
        return result;
    }

    @Override
    protected void onDrawGame(Canvas canvas, float left, float top, float cell) {
        if (nextPieceView != null) nextPieceView.setBlockSize(cell);
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < columns; c++) {
                if (board[r][c] != 0) drawCell(canvas, left, top, cell, c, r, colorSecondary);
            }
        }
        if (activePiece != null) {
            if (positionGuideEnabled) {
                int landingY = pieceY;
                while (!collides(activePiece, pieceX, landingY + 1)) landingY++;
                int guideColor = withThemeAlpha(colorAccent, 72);
                for (int r = 0; r < 4; r++) {
                    for (int c = 0; c < 4; c++) {
                        int y = landingY + r;
                        if (activePiece[r][c] != 0 && y >= 0) {
                            drawCell(canvas, left, top, cell, pieceX + c, y, guideColor);
                        }
                    }
                }
            }
            for (int r = 0; r < 4; r++) {
                for (int c = 0; c < 4; c++) {
                    int y = pieceY + r;
                    if (activePiece[r][c] != 0 && y >= 0) drawCell(canvas, left, top, cell, pieceX + c, y, colorAccent);
                }
            }
        }
    }
}
