package wallet.classicgames;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.View;

import java.util.Arrays;
import java.util.Random;

/** Android-native mini-game renderer and fixed-step game loop. */
public final class ClassicGameEngineView extends View {
    public static final int LEFT = 0;
    public static final int RIGHT = 1;
    public static final int UP = 2;
    public static final int DOWN = 3;
    public static final int BUTTON_A = 4;
    public static final int BUTTON_B = 5;

    public interface StatsListener {
        void onStatsChanged(int score, int level, boolean gameOver);
    }

    private static final String SNAKE = "snake";
    private static final String BLOCK = "block";
    private static final String PADDLE = "paddle";
    private static final String MINES = "mines";
    private static final String BRICK = "brick";
    private static final String TRAFFIC = "traffic";
    private static final String DEFENDER = "defender";
    private static final String FOUR = "four";
    private static final int BW = 10;
    private static final int BH = 20;
    private static final int[] LINE_POINTS = {0, 40, 100, 300, 1200};
    private static final int[] SHAPES = {
            0x0F00, 0x2222, 0x00F0, 0x4444,
            0x6600, 0x6600, 0x6600, 0x6600,
            0x4E00, 0x4640, 0x0E40, 0x4C40,
            0x6C00, 0x4620, 0x06C0, 0x8C40,
            0xC600, 0x2640, 0x0C60, 0x4C80,
            0x8E00, 0x6440, 0x0E20, 0x44C0,
            0x2E00, 0x4460, 0x0E80, 0xC440
    };

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final Runnable loop = new Runnable() {
        @Override public void run() {
            if (!attached || paused || gameOver || gameId == null) return;
            tick();
            notifyStats();
            invalidate();
            if (attached && !paused && !gameOver) handler.postDelayed(this, 75L);
        }
    };

    private StatsListener statsListener;
    private String gameId;
    private int score;
    private int level = 1;
    private boolean paused;
    private boolean gameOver;
    private boolean attached;
    private int boardCols = BW;
    private int boardRows = BH;
    private float cellSize;
    private float boardLeft;
    private float boardTop;
    private int backgroundColor;
    private int foregroundColor;
    private int secondaryColor;
    private int accentColor;
    private int accentAltColor;

    // Shared board storage for grid-based games.
    private byte[] board = new byte[BW * BH];

    // Snake.
    private int[] snake = new int[240];
    private int snakeLength;
    private int snakeHead;
    private int snakeDirection;
    private int snakeQueuedDirection;
    private int snakeFood;
    private int snakeTimer;

    // Block Fall.
    private int activePiece;
    private int activeRotation;
    private int activeX;
    private int activeY;
    private int blockTimer;
    private int lines;
    private int blockLevel;

    // Pixel Paddle.
    private float paddlePlayer;
    private float paddleCpu;
    private float ballX;
    private float ballY;
    private float ballVx;
    private float ballVy;
    private boolean paddleServing;
    private int paddleMisses;

    // Mine Sweep.
    private boolean[] mines;
    private boolean[] revealed;
    private boolean[] flagged;
    private byte[] adjacent;
    private int cursorX;
    private int cursorY;
    private int revealedCount;
    private int mineCount;
    private boolean minesPlaced;

    // Brick Buster.
    private float brickPaddle;
    private float brickBallX;
    private float brickBallY;
    private float brickBallVx;
    private float brickBallVy;
    private boolean brickLaunched;
    private int brickLives;

    // Traffic Dash.
    private int trafficLane;
    private int trafficTimer;
    private int trafficSpeed;
    private int trafficLives;

    // Star Defender.
    private boolean[] aliens;
    private int alienDirection;
    private int alienStepTimer;
    private int playerX;
    private int playerBulletX;
    private int playerBulletY;
    private boolean playerBulletOn;
    private int enemyBulletX;
    private int enemyBulletY;
    private boolean enemyBulletOn;
    private int defenderLives;

    // Four Drop.
    private int[] fourBoard;
    private int fourCursor;
    private int fourMoves;

    public ClassicGameEngineView(Context context) {
        super(context);
        initialize();
    }

    public ClassicGameEngineView(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public ClassicGameEngineView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    private void initialize() {
        setFocusable(true);
        resolveThemeColors();
    }

    private void resolveThemeColors() {
        backgroundColor = resolveColor(android.R.attr.colorBackground, 0xFF202124);
        foregroundColor = resolveColor(android.R.attr.textColorPrimary, 0xFFFFFFFF);
        secondaryColor = resolveColor(android.R.attr.textColorSecondary, 0xFFB0B0B0);
        accentColor = resolveColor(androidx.appcompat.R.attr.colorPrimary, foregroundColor);
        accentAltColor = resolveColor(androidx.appcompat.R.attr.colorAccent, accentColor);
        // AppCompat themes expose colorAccent even when Material attributes are unavailable.
        if (accentColor == foregroundColor) {
            accentColor = resolveColor(androidx.appcompat.R.attr.colorAccent, foregroundColor);
        }
    }

    private int resolveColor(int attribute, int fallback) {
        android.util.TypedValue value = new android.util.TypedValue();
        if (!getContext().getTheme().resolveAttribute(attribute, value, true)) return fallback;
        if (value.resourceId != 0) {
            try {
                android.content.res.ColorStateList colors =
                        androidx.core.content.ContextCompat.getColorStateList(getContext(), value.resourceId);
                return colors == null ? fallback : colors.getDefaultColor();
            } catch (RuntimeException ignored) {
                return fallback;
            }
        }
        return value.data;
    }

    public void setStatsListener(StatsListener listener) {
        statsListener = listener;
        notifyStats();
    }

    public void startGame(String id) {
        gameId = id;
        paused = false;
        gameOver = false;
        score = 0;
        level = 1;
        Arrays.fill(board, (byte) 0);
        resetSelectedGame();
        notifyStats();
        startLoop();
        invalidate();
    }

    public void restartGame() {
        if (gameId != null) startGame(gameId);
    }

    public void setPaused(boolean value) {
        paused = value && !gameOver;
        if (paused) handler.removeCallbacks(loop);
        else startLoop();
        invalidate();
    }

    public void pressControl(int control) {
        if (gameId == null || gameOver || paused) return;
        switch (gameId) {
            case SNAKE: inputSnake(control); break;
            case BLOCK: inputBlock(control); break;
            case PADDLE: inputPaddle(control); break;
            case MINES: inputMines(control); break;
            case BRICK: inputBrick(control); break;
            case TRAFFIC: inputTraffic(control); break;
            case DEFENDER: inputDefender(control); break;
            case FOUR: inputFour(control); break;
            default: break;
        }
        invalidate();
        notifyStats();
    }

    private void resetSelectedGame() {
        if (SNAKE.equals(gameId)) resetSnake();
        else if (BLOCK.equals(gameId)) resetBlock();
        else if (PADDLE.equals(gameId)) resetPaddle();
        else if (MINES.equals(gameId)) resetMines();
        else if (BRICK.equals(gameId)) resetBrick();
        else if (TRAFFIC.equals(gameId)) resetTraffic();
        else if (DEFENDER.equals(gameId)) resetDefender();
        else if (FOUR.equals(gameId)) resetFour();
    }

    private void startLoop() {
        handler.removeCallbacks(loop);
        if (attached && !paused && !gameOver && gameId != null) handler.postDelayed(loop, 75L);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        startLoop();
    }

    @Override protected void onDetachedFromWindow() {
        attached = false;
        handler.removeCallbacks(loop);
        super.onDetachedFromWindow();
    }

    private void finishGame() {
        if (gameOver) return;
        gameOver = true;
        handler.removeCallbacks(loop);
    }

    private void addScore(int value) {
        score = Math.max(0, score + value);
    }

    private void notifyStats() {
        if (statsListener != null) statsListener.onStatsChanged(score, level, gameOver);
    }

    private void tick() {
        if (SNAKE.equals(gameId)) tickSnake();
        else if (BLOCK.equals(gameId)) tickBlock();
        else if (PADDLE.equals(gameId)) tickPaddle();
        else if (BRICK.equals(gameId)) tickBrick();
        else if (TRAFFIC.equals(gameId)) tickTraffic();
        else if (DEFENDER.equals(gameId)) tickDefender();
    }

    // ---------------------------------------------------------------- Snake
    private void resetSnake() {
        boardCols = 16;
        boardRows = 20;
        snakeLength = 4;
        snakeHead = 3;
        int startX = boardCols / 3;
        int startY = boardRows / 2;
        for (int i = 0; i < snakeLength; i++) snake[i] = startX + i + (startY * boardCols);
        snakeDirection = 1;
        snakeQueuedDirection = 1;
        snakeTimer = 0;
        snakeFood = random.nextInt(boardCols * boardRows);
        ensureSnakeFood();
    }

    private void inputSnake(int control) {
        int wanted = control == UP ? 0 : control == RIGHT ? 1 : control == DOWN ? 2 : control == LEFT ? 3 : -1;
        if (wanted >= 0 && wanted != ((snakeDirection + 2) & 3)) snakeQueuedDirection = wanted;
    }

    private void tickSnake() {
        if (++snakeTimer < Math.max(2, 7 - level / 2)) return;
        snakeTimer = 0;
        snakeDirection = snakeQueuedDirection;
        int head = snake[snakeHead];
        int x = head % boardCols;
        int y = head / boardCols;
        if (snakeDirection == 0) y--;
        else if (snakeDirection == 1) x++;
        else if (snakeDirection == 2) y++;
        else x--;
        if (x < 0 || y < 0 || x >= boardCols || y >= boardRows) { finishGame(); return; }
        int next = y * boardCols + x;
        boolean eating = next == snakeFood;
        for (int i = 0; i < snakeLength - (eating ? 0 : 1); i++) {
            int at = snake[(snakeHead - i + snake.length) % snake.length];
            if (at == next) { finishGame(); return; }
        }
        snakeHead = (snakeHead + 1) % snake.length;
        snake[snakeHead] = next;
        if (eating) {
            snakeLength = Math.min(snake.length, snakeLength + 1);
            addScore(10);
            level = 1 + score / 100;
            ensureSnakeFood();
        }
    }

    private void ensureSnakeFood() {
        for (int attempt = 0; attempt < boardCols * boardRows; attempt++) {
            int candidate = random.nextInt(boardCols * boardRows);
            boolean occupied = false;
            for (int i = 0; i < snakeLength; i++) {
                if (snake[(snakeHead - i + snake.length) % snake.length] == candidate) {
                    occupied = true;
                    break;
                }
            }
            if (!occupied) { snakeFood = candidate; return; }
        }
        finishGame();
    }

    // -------------------------------------------------------------- Block Fall
    private void resetBlock() {
        boardCols = BW;
        boardRows = BH;
        lines = 0;
        blockLevel = 1;
        spawnBlock();
    }

    private void spawnBlock() {
        activePiece = random.nextInt(7);
        activeRotation = 0;
        activeX = 3;
        activeY = 0;
        blockTimer = 0;
        if (!blockFits(activePiece, activeRotation, activeX, activeY)) finishGame();
    }

    private void inputBlock(int control) {
        if (control == LEFT && blockFits(activePiece, activeRotation, activeX - 1, activeY)) activeX--;
        else if (control == RIGHT && blockFits(activePiece, activeRotation, activeX + 1, activeY)) activeX++;
        else if (control == DOWN) dropBlockOne();
        else if (control == BUTTON_A) {
            int next = (activeRotation + 1) & 3;
            if (blockFits(activePiece, next, activeX, activeY)) activeRotation = next;
        } else if (control == BUTTON_B) {
            while (blockFits(activePiece, activeRotation, activeX, activeY + 1)) activeY++;
            lockBlock();
        }
    }

    private boolean blockFits(int piece, int rotation, int px, int py) {
        int mask = SHAPES[piece * 4 + rotation];
        for (int i = 0; i < 16; i++) {
            if ((mask & (0x8000 >> i)) == 0) continue;
            int x = px + (i & 3), y = py + (i >> 2);
            if (x < 0 || x >= BW || y >= BH) return false;
            if (y >= 0 && board[y * BW + x] != 0) return false;
        }
        return true;
    }

    private void tickBlock() {
        if (++blockTimer >= Math.max(2, 16 - blockLevel)) {
            blockTimer = 0;
            dropBlockOne();
        }
    }

    private void dropBlockOne() {
        if (blockFits(activePiece, activeRotation, activeX, activeY + 1)) activeY++;
        else lockBlock();
    }

    private void lockBlock() {
        int mask = SHAPES[activePiece * 4 + activeRotation];
        for (int i = 0; i < 16; i++) {
            if ((mask & (0x8000 >> i)) == 0) continue;
            int x = activeX + (i & 3), y = activeY + (i >> 2);
            if (y >= 0 && x >= 0 && x < BW && y < BH) board[y * BW + x] = (byte) (activePiece + 1);
        }
        int removed = 0;
        for (int y = BH - 1; y >= 0; y--) {
            boolean full = true;
            for (int x = 0; x < BW; x++) if (board[y * BW + x] == 0) { full = false; break; }
            if (!full) continue;
            removed++;
            for (int row = y; row > 0; row--) System.arraycopy(board, (row - 1) * BW, board, row * BW, BW);
            Arrays.fill(board, 0, BW, (byte) 0);
            y++;
        }
        if (removed > 0) {
            lines += removed;
            addScore(LINE_POINTS[removed] * blockLevel);
            blockLevel = 1 + lines / 10;
            level = blockLevel;
        }
        spawnBlock();
    }

    // ------------------------------------------------------------ Pixel Paddle
    private void resetPaddle() {
        boardCols = 12;
        boardRows = 16;
        paddlePlayer = boardCols / 2f;
        paddleCpu = boardCols / 2f;
        ballX = boardCols / 2f;
        ballY = boardRows - 3;
        ballVx = 0.12f;
        ballVy = -0.22f;
        paddleServing = true;
        paddleMisses = 0;
    }

    private void inputPaddle(int control) {
        if (control == LEFT) paddlePlayer = Math.max(1.5f, paddlePlayer - 1f);
        else if (control == RIGHT) paddlePlayer = Math.min(boardCols - 1.5f, paddlePlayer + 1f);
        else if (control == BUTTON_A && paddleServing) {
            paddleServing = false;
            ballVx = random.nextBoolean() ? 0.15f : -0.15f;
            ballVy = -0.25f;
        }
    }

    private void tickPaddle() {
        if (paddleServing) {
            ballX = paddlePlayer;
            ballY = boardRows - 3;
            return;
        }
        paddleCpu += Math.max(-0.16f, Math.min(0.16f, ballX - paddleCpu));
        ballX += ballVx;
        ballY += ballVy;
        if (ballX < 0.5f || ballX > boardCols - 0.5f) ballVx = -ballVx;
        if (ballY < 1.2f && ballVy < 0) {
            if (Math.abs(ballX - paddleCpu) < 1.5f) ballVy = Math.abs(ballVy);
            else { paddleServing = true; paddleMisses++; if (paddleMisses >= 7) finishGame(); }
        }
        if (ballY > boardRows - 2.2f && ballVy > 0) {
            if (Math.abs(ballX - paddlePlayer) < 1.7f) {
                ballVy = -Math.abs(ballVy) * 1.03f;
                ballVx += (ballX - paddlePlayer) * 0.06f;
                addScore(5);
                level = 1 + score / 100;
            } else { finishGame(); }
        }
    }

    // --------------------------------------------------------------- Mine Sweep
    private void resetMines() {
        boardCols = 10;
        boardRows = 10;
        mines = new boolean[100];
        revealed = new boolean[100];
        flagged = new boolean[100];
        adjacent = new byte[100];
        cursorX = boardCols / 2;
        cursorY = boardRows / 2;
        mineCount = 12;
        minesPlaced = false;
        revealedCount = 0;
    }

    private void inputMines(int control) {
        if (control == LEFT) cursorX = Math.max(0, cursorX - 1);
        else if (control == RIGHT) cursorX = Math.min(boardCols - 1, cursorX + 1);
        else if (control == UP) cursorY = Math.max(0, cursorY - 1);
        else if (control == DOWN) cursorY = Math.min(boardRows - 1, cursorY + 1);
        else if (control == BUTTON_A) revealMineCell(cursorY * boardCols + cursorX);
        else if (control == BUTTON_B) {
            int at = cursorY * boardCols + cursorX;
            if (!revealed[at]) flagged[at] = !flagged[at];
        }
    }

    private void placeMines(int safeCell) {
        int left = mineCount;
        int sx = safeCell % boardCols, sy = safeCell / boardCols;
        while (left > 0) {
            int candidate = random.nextInt(boardCols * boardRows);
            int x = candidate % boardCols, y = candidate / boardCols;
            if (mines[candidate] || (Math.abs(x - sx) <= 1 && Math.abs(y - sy) <= 1)) continue;
            mines[candidate] = true;
            left--;
        }
        for (int y = 0; y < boardRows; y++) {
            for (int x = 0; x < boardCols; x++) {
                int count = 0;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx, ny = y + dy;
                    if (nx >= 0 && ny >= 0 && nx < boardCols && ny < boardRows
                            && mines[ny * boardCols + nx]) count++;
                }
                adjacent[y * boardCols + x] = (byte) count;
            }
        }
        minesPlaced = true;
    }

    private void revealMineCell(int start) {
        if (flagged[start] || revealed[start]) return;
        if (!minesPlaced) placeMines(start);
        if (mines[start]) { finishGame(); return; }
        int[] stack = new int[100];
        boolean[] queued = new boolean[100];
        int size = 0;
        stack[size++] = start;
        queued[start] = true;
        while (size > 0) {
            int at = stack[--size];
            if (revealed[at] || flagged[at]) continue;
            revealed[at] = true;
            revealedCount++;
            if (adjacent[at] == 0) {
                int x = at % boardCols, y = at / boardCols;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx, ny = y + dy;
                    if (nx < 0 || ny < 0 || nx >= boardCols || ny >= boardRows) continue;
                    int next = ny * boardCols + nx;
                    if (!mines[next] && !queued[next]) { queued[next] = true; stack[size++] = next; }
                }
            }
        }
        addScore(1);
        if (revealedCount >= boardCols * boardRows - mineCount) {
            addScore(100);
            finishGame();
        }
    }

    // -------------------------------------------------------------- Brick Buster
    private void resetBrick() {
        boardCols = 8;
        boardRows = 12;
        for (int y = 0; y < 5; y++) for (int x = 0; x < boardCols; x++) board[y * boardCols + x] = (byte) (1 + (y % 3));
        brickPaddle = boardCols / 2f;
        brickLives = 3;
        resetBrickBall();
    }

    private void resetBrickBall() {
        brickBallX = brickPaddle;
        brickBallY = boardRows - 2.5f;
        brickBallVx = 0.12f;
        brickBallVy = -0.22f;
        brickLaunched = false;
    }

    private void inputBrick(int control) {
        if (control == LEFT) brickPaddle = Math.max(1f, brickPaddle - 1f);
        else if (control == RIGHT) brickPaddle = Math.min(boardCols - 1f, brickPaddle + 1f);
        else if (control == BUTTON_A && !brickLaunched) brickLaunched = true;
    }

    private void tickBrick() {
        if (!brickLaunched) { brickBallX = brickPaddle; return; }
        brickBallX += brickBallVx;
        brickBallY += brickBallVy;
        if (brickBallX < 0.3f || brickBallX > boardCols - 0.3f) brickBallVx = -brickBallVx;
        if (brickBallY < 0.5f) brickBallVy = Math.abs(brickBallVy);
        if (brickBallY > boardRows - 2.2f && brickBallVy > 0
                && Math.abs(brickBallX - brickPaddle) < 1.4f) {
            brickBallVy = -Math.abs(brickBallVy);
            brickBallVx += (brickBallX - brickPaddle) * 0.05f;
        }
        int bx = (int) brickBallX;
        int by = (int) brickBallY;
        if (by >= 0 && by < 5 && bx >= 0 && bx < boardCols) {
            int at = by * boardCols + bx;
            if (board[at] > 0) {
                board[at]--;
                brickBallVy = -brickBallVy;
                if (board[at] == 0) addScore(10);
            }
        }
        boolean remaining = false;
        for (byte value : board) if (value > 0) { remaining = true; break; }
        if (!remaining) {
            level++;
            for (int y = 0; y < 5; y++) for (int x = 0; x < boardCols; x++) board[y * boardCols + x] = (byte) (1 + ((x + y + level) % 3));
            resetBrickBall();
        }
        if (brickBallY > boardRows) {
            brickLives--;
            if (brickLives <= 0) finishGame();
            else resetBrickBall();
        }
    }

    // --------------------------------------------------------------- Traffic Dash
    private void resetTraffic() {
        boardCols = 4;
        boardRows = 12;
        Arrays.fill(board, (byte) 0);
        trafficLane = 1;
        trafficTimer = 0;
        trafficSpeed = 8;
        trafficLives = 3;
    }

    private void inputTraffic(int control) {
        if (control == LEFT) trafficLane = Math.max(0, trafficLane - 1);
        else if (control == RIGHT) trafficLane = Math.min(boardCols - 1, trafficLane + 1);
        else if (control == UP) trafficSpeed = Math.max(3, trafficSpeed - 1);
        else if (control == DOWN) trafficSpeed = Math.min(12, trafficSpeed + 1);
    }

    private void tickTraffic() {
        if (++trafficTimer < trafficSpeed) return;
        trafficTimer = 0;
        for (int y = boardRows - 1; y > 0; y--) {
            for (int x = 0; x < boardCols; x++) board[y * boardCols + x] = board[(y - 1) * boardCols + x];
        }
        for (int x = 0; x < boardCols; x++) board[x] = 0;
        if (random.nextInt(100) < 62) board[random.nextInt(boardCols)] = 1;
        if (board[(boardRows - 1) * boardCols + trafficLane] != 0) {
            trafficLives--;
            if (trafficLives <= 0) { finishGame(); return; }
        } else addScore(5);
        level = 1 + score / 100;
        trafficSpeed = Math.max(3, 8 - level / 2);
    }

    // --------------------------------------------------------------- Star Defender
    private void resetDefender() {
        boardCols = 8;
        boardRows = 16;
        aliens = new boolean[40];
        Arrays.fill(aliens, true);
        alienDirection = 1;
        alienStepTimer = 0;
        playerX = boardCols / 2;
        playerBulletOn = false;
        enemyBulletOn = false;
        defenderLives = 3;
    }

    private void inputDefender(int control) {
        if (control == LEFT) playerX = Math.max(0, playerX - 1);
        else if (control == RIGHT) playerX = Math.min(boardCols - 1, playerX + 1);
        else if (control == BUTTON_A && !playerBulletOn) {
            playerBulletOn = true;
            playerBulletX = playerX;
            playerBulletY = boardRows - 3;
        }
    }

    private void tickDefender() {
        if (++alienStepTimer >= Math.max(2, 7 - level / 2)) {
            alienStepTimer = 0;
            boolean edge = false;
            for (int i = 0; i < aliens.length; i++) {
                if (!aliens[i]) continue;
                int x = i % boardCols;
                if ((alienDirection < 0 && x == 0) || (alienDirection > 0 && x == boardCols - 1)) edge = true;
            }
            boolean[] movedAliens = new boolean[aliens.length];
            if (edge) {
                alienDirection = -alienDirection;
                for (int i = 0; i < aliens.length; i++) {
                    if (!aliens[i]) continue;
                    int nextRow = i / boardCols + 1;
                    if (nextRow >= boardRows - 3) { finishGame(); return; }
                    movedAliens[nextRow * boardCols + i % boardCols] = true;
                }
            } else {
                for (int i = 0; i < aliens.length; i++) {
                    if (!aliens[i]) continue;
                    int nextColumn = i % boardCols + alienDirection;
                    movedAliens[(i / boardCols) * boardCols + nextColumn] = true;
                }
            }
            aliens = movedAliens;
            if (!enemyBulletOn && random.nextInt(4) == 0) {
                int chosen = random.nextInt(aliens.length);
                for (int i = 0; i < aliens.length; i++) {
                    int at = (chosen + i) % aliens.length;
                    if (aliens[at]) { enemyBulletOn = true; enemyBulletX = at % boardCols; enemyBulletY = at / boardCols + 1; break; }
                }
            }
        }
        if (playerBulletOn) {
            playerBulletY--;
            if (playerBulletY < 0) playerBulletOn = false;
            else {
                int row = Math.min(4, playerBulletY * 5 / boardRows);
                int at = row * boardCols + playerBulletX;
                if (at >= 0 && at < aliens.length && aliens[at]) {
                    aliens[at] = false;
                    playerBulletOn = false;
                    addScore(10);
                    level = 1 + score / 100;
                }
            }
        }
        if (enemyBulletOn) {
            enemyBulletY++;
            if (enemyBulletY >= boardRows - 2) {
                enemyBulletOn = false;
                if (enemyBulletX == playerX) {
                    defenderLives--;
                    if (defenderLives <= 0) finishGame();
                }
            }
        }
        boolean any = false;
        for (boolean alive : aliens) if (alive) { any = true; break; }
        if (!any) {
            level++;
            Arrays.fill(aliens, true);
            alienDirection = 1;
            addScore(50);
        }
    }

    // ---------------------------------------------------------------- Four Drop
    private void resetFour() {
        boardCols = 7;
        boardRows = 6;
        fourBoard = new int[42];
        fourCursor = 3;
        fourMoves = 0;
    }

    private void inputFour(int control) {
        if (control == LEFT) fourCursor = Math.max(0, fourCursor - 1);
        else if (control == RIGHT) fourCursor = Math.min(6, fourCursor + 1);
        else if (control == BUTTON_A) {
            if (!dropFour(fourCursor, 1)) return;
            fourMoves++;
            if (hasFourWon(1)) { addScore(100); finishGame(); return; }
            if (fourMoves >= 42) { finishGame(); return; }
            int cpu = chooseFourColumn();
            if (cpu >= 0) {
                dropFour(cpu, 2);
                fourMoves++;
                if (hasFourWon(2)) finishGame();
            }
            if (fourMoves >= 42) finishGame();
        }
    }

    private boolean dropFour(int col, int player) {
        for (int row = boardRows - 1; row >= 0; row--) {
            int at = row * boardCols + col;
            if (fourBoard[at] == 0) { fourBoard[at] = player; return true; }
        }
        return false;
    }

    private int chooseFourColumn() {
        for (int player : new int[]{2, 1}) {
            for (int col = 0; col < boardCols; col++) {
                int row = findFourRow(col);
                if (row < 0) continue;
                fourBoard[row * boardCols + col] = player;
                boolean wins = hasFourWon(player);
                fourBoard[row * boardCols + col] = 0;
                if (wins) return col;
            }
        }
        int[] order = {3, 2, 4, 1, 5, 0, 6};
        for (int col : order) if (findFourRow(col) >= 0) return col;
        return -1;
    }

    private int findFourRow(int col) {
        for (int row = boardRows - 1; row >= 0; row--) if (fourBoard[row * boardCols + col] == 0) return row;
        return -1;
    }

    private boolean hasFourWon(int player) {
        int[][] dirs = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};
        for (int y = 0; y < boardRows; y++) for (int x = 0; x < boardCols; x++) {
            if (fourBoard[y * boardCols + x] != player) continue;
            for (int[] dir : dirs) {
                int count = 1;
                for (int sign : new int[]{-1, 1}) {
                    int nx = x + dir[0] * sign, ny = y + dir[1] * sign;
                    while (nx >= 0 && ny >= 0 && nx < boardCols && ny < boardRows
                            && fourBoard[ny * boardCols + nx] == player) {
                        count++;
                        nx += dir[0] * sign;
                        ny += dir[1] * sign;
                    }
                }
                if (count >= 4) return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- Drawing
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(backgroundColor);
        if (gameId == null) return;
        calculateBoard(canvas.getWidth(), canvas.getHeight());
        drawBoardFrame(canvas);
        if (SNAKE.equals(gameId)) drawSnake(canvas);
        else if (BLOCK.equals(gameId)) drawBlock(canvas);
        else if (PADDLE.equals(gameId)) drawPaddle(canvas);
        else if (MINES.equals(gameId)) drawMines(canvas);
        else if (BRICK.equals(gameId)) drawBrick(canvas);
        else if (TRAFFIC.equals(gameId)) drawTraffic(canvas);
        else if (DEFENDER.equals(gameId)) drawDefender(canvas);
        else if (FOUR.equals(gameId)) drawFour(canvas);
        if (paused || gameOver) {
            String message = getResources().getString(
                    paused ? wallet.main.R.string.classic_paused : wallet.main.R.string.classic_game_over);
            drawStateOverlay(canvas, message);
        }
    }

    private void calculateBoard(int width, int height) {
        cellSize = Math.max(1f, Math.min((width - getPaddingLeft() - getPaddingRight()) / (float) (boardCols + 1),
                (height - getPaddingTop() - getPaddingBottom()) / (float) (boardRows + 1)));
        boardLeft = (width - boardCols * cellSize) / 2f;
        boardTop = (height - boardRows * cellSize) / 2f;
    }

    private void drawBoardFrame(Canvas canvas) {
        rect.set(boardLeft - cellSize * 0.22f, boardTop - cellSize * 0.22f,
                boardLeft + boardCols * cellSize + cellSize * 0.22f,
                boardTop + boardRows * cellSize + cellSize * 0.22f);
        paint.setColor(withAlpha(foregroundColor, 28));
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(rect, cellSize * 0.18f, cellSize * 0.18f, paint);
        paint.setColor(withAlpha(foregroundColor, 95));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, cellSize * 0.035f));
        canvas.drawRoundRect(rect, cellSize * 0.18f, cellSize * 0.18f, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int y = 0; y < boardRows; y++) {
            for (int x = 0; x < boardCols; x++) drawCell(canvas, x, y, withAlpha(secondaryColor, 18), false);
        }
    }

    private void drawCell(Canvas canvas, int x, int y, int color, boolean active) {
        float inset = cellSize * (active ? 0.10f : 0.13f);
        rect.set(boardLeft + x * cellSize + inset, boardTop + y * cellSize + inset,
                boardLeft + (x + 1) * cellSize - inset, boardTop + (y + 1) * cellSize - inset);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawRoundRect(rect, cellSize * 0.08f, cellSize * 0.08f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, cellSize * 0.035f));
        paint.setColor(withAlpha(active ? foregroundColor : secondaryColor, active ? 170 : 60));
        canvas.drawRoundRect(rect, cellSize * 0.08f, cellSize * 0.08f, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private int colorFor(int index) {
        if (index % 3 == 0) return accentColor;
        if (index % 3 == 1) return accentAltColor;
        return foregroundColor;
    }

    private void drawSnake(Canvas canvas) {
        int foodX = snakeFood % boardCols, foodY = snakeFood / boardCols;
        drawCell(canvas, foodX, foodY, accentAltColor, true);
        for (int i = snakeLength - 1; i >= 0; i--) {
            int at = snake[(snakeHead - i + snake.length) % snake.length];
            drawCell(canvas, at % boardCols, at / boardCols, i == 0 ? accentColor : colorFor(i), true);
        }
    }

    private void drawBlock(Canvas canvas) {
        for (int y = 0; y < BH; y++) for (int x = 0; x < BW; x++) {
            int value = board[y * BW + x];
            if (value != 0) drawCell(canvas, x, y, colorFor(value - 1), true);
        }
        int mask = SHAPES[activePiece * 4 + activeRotation];
        for (int i = 0; i < 16; i++) {
            if ((mask & (0x8000 >> i)) == 0) continue;
            int x = activeX + (i & 3), y = activeY + (i >> 2);
            if (y >= 0) drawCell(canvas, x, y, colorFor(activePiece), true);
        }
    }

    private void drawPaddle(Canvas canvas) {
        drawBar(canvas, paddleCpu, 1.0f, accentAltColor, 2.3f);
        drawBar(canvas, paddlePlayer, boardRows - 2.0f, accentColor, 2.8f);
        drawCell(canvas, clamp((int) ballX, 0, boardCols - 1), clamp((int) ballY, 0, boardRows - 1), foregroundColor, true);
    }

    private void drawBar(Canvas canvas, float center, float y, int color, float width) {
        rect.set(boardLeft + (center - width / 2f) * cellSize,
                boardTop + y * cellSize,
                boardLeft + (center + width / 2f) * cellSize,
                boardTop + (y + 0.45f) * cellSize);
        paint.setColor(color);
        canvas.drawRoundRect(rect, cellSize * 0.12f, cellSize * 0.12f, paint);
    }

    private void drawMines(Canvas canvas) {
        for (int y = 0; y < boardRows; y++) for (int x = 0; x < boardCols; x++) {
            int at = y * boardCols + x;
            if (revealed[at]) {
                drawCell(canvas, x, y, withAlpha(accentColor, 95), true);
                if (mines[at]) drawTinyText(canvas, "×", x, y, foregroundColor);
                else if (adjacent[at] > 0) drawTinyText(canvas, String.valueOf(adjacent[at]), x, y, colorFor(adjacent[at]));
            } else if (flagged[at]) {
                drawCell(canvas, x, y, accentAltColor, true);
            }
        }
        drawCell(canvas, cursorX, cursorY, withAlpha(accentColor, 110), true);
    }

    private void drawTinyText(Canvas canvas, String text, int x, int y, int color) {
        paint.setColor(color);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(cellSize * 0.58f);
        canvas.drawText(text, boardLeft + (x + 0.5f) * cellSize,
                boardTop + (y + 0.70f) * cellSize, paint);
    }

    private void drawBrick(Canvas canvas) {
        for (int y = 0; y < 5; y++) for (int x = 0; x < boardCols; x++) {
            int value = board[y * boardCols + x];
            if (value > 0) drawCell(canvas, x, y, colorFor(value - 1), true);
        }
        drawBar(canvas, brickPaddle, boardRows - 1.6f, accentColor, 2.2f);
        drawCell(canvas, clamp((int) brickBallX, 0, boardCols - 1), clamp((int) brickBallY, 0, boardRows - 1), foregroundColor, true);
    }

    private void drawTraffic(Canvas canvas) {
        for (int lane = 1; lane < boardCols; lane++) {
            float x = boardLeft + lane * cellSize;
            paint.setColor(withAlpha(secondaryColor, 80));
            paint.setStrokeWidth(Math.max(1f, cellSize * 0.035f));
            canvas.drawLine(x, boardTop, x, boardTop + boardRows * cellSize, paint);
        }
        for (int y = 0; y < boardRows; y++) for (int x = 0; x < boardCols; x++) {
            if (board[y * boardCols + x] != 0) drawCell(canvas, x, y, accentAltColor, true);
        }
        drawCell(canvas, trafficLane, boardRows - 1, accentColor, true);
    }

    private void drawDefender(Canvas canvas) {
        for (int i = 0; i < aliens.length; i++) if (aliens[i]) {
            int row = i / boardCols, col = i % boardCols;
            drawCell(canvas, col, row + 1, colorFor(row), true);
        }
        drawCell(canvas, playerX, boardRows - 2, accentColor, true);
        if (playerBulletOn) drawCell(canvas, playerBulletX, playerBulletY, foregroundColor, true);
        if (enemyBulletOn) drawCell(canvas, enemyBulletX, enemyBulletY, accentAltColor, true);
    }

    private void drawFour(Canvas canvas) {
        for (int y = 0; y < boardRows; y++) for (int x = 0; x < boardCols; x++) {
            int value = fourBoard[y * boardCols + x];
            if (value == 1) drawCell(canvas, x, y, accentColor, true);
            else if (value == 2) drawCell(canvas, x, y, accentAltColor, true);
        }
        if (findFourRow(fourCursor) >= 0) {
            paint.setColor(withAlpha(foregroundColor, 115));
            paint.setStrokeWidth(Math.max(1f, cellSize * 0.06f));
            float x = boardLeft + (fourCursor + 0.5f) * cellSize;
            canvas.drawLine(x, boardTop - cellSize * 0.12f, x, boardTop + cellSize * 0.15f, paint);
        }
    }

    private void drawStateOverlay(Canvas canvas, String message) {
        paint.setColor(withAlpha(backgroundColor, 205));
        rect.set(boardLeft, boardTop + boardRows * cellSize * 0.40f,
                boardLeft + boardCols * cellSize, boardTop + boardRows * cellSize * 0.60f);
        canvas.drawRoundRect(rect, cellSize * 0.15f, cellSize * 0.15f, paint);
        paint.setColor(foregroundColor);
        paint.setTextAlign(Paint.Align.CENTER);
        float textSize = Math.max(10f, cellSize * 0.70f);
        paint.setTextSize(textSize);
        float maxTextWidth = boardCols * cellSize * 0.90f;
        while (paint.measureText(message) > maxTextWidth && textSize > 10f) {
            textSize = Math.max(10f, textSize - 1f);
            paint.setTextSize(textSize);
        }
        canvas.drawText(message, boardLeft + boardCols * cellSize / 2f,
                boardTop + boardRows * cellSize / 2f + cellSize * 0.25f, paint);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
