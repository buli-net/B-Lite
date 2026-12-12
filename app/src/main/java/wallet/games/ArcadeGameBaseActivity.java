package wallet.games;

import android.os.Bundle;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.media.AudioManager;
import android.media.ToneGenerator;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;

import wallet.main.R;
import wallet.ui.BaseActivity;

/** Hosts one self-contained offline arcade game. */
public abstract class ArcadeGameBaseActivity extends BaseActivity implements ArcadeGameView.Listener {
    protected abstract String getGameKey();
    protected final int getGameLayout() { return R.layout.activity_game_handheld; }
    private static final int SAVE_VERSION = 1;

    private String game = ArcadeGameView.GAME_TETRIS;
    private ArcadeGameView gameView;
    private TextView scoreView;
    private TextView bestView;
    private TextView levelView;
    private Button pauseButton;
    private Button actionButton;
    private Button soundButton;
    private ToneGenerator toneGenerator;
    private boolean soundEnabled;
    private boolean paused;
    private boolean gameOverDialogShown;
    private int bestScore;
    private Bundle pendingSavedGameState;
    private boolean pendingSavedPaused;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        game = getGameKey();
        if (!ArcadeGameView.isSupported(game)) {
            throw new IllegalStateException("Unsupported game activity configuration");
        }
        setContentView(getGameLayout());

        Toolbar toolbar = findViewById(R.id.arcadeGameToolbar);
        setSupportActionBar(toolbar);
        int titleRes = getGameTitleResource();
        toolbar.setTitle(titleRes);
        TextView headerTitle = findViewById(R.id.arcadeHeaderTitle);
        TextView headerHint = findViewById(R.id.arcadeHeaderHint);
        TextView boardSize = findViewById(R.id.arcadeBoardSize);
        headerTitle.setText(titleRes);
        headerHint.setText(getGameHintResource());
        boardSize.setText(getGameBoardSize());
        findViewById(R.id.arcadeNextSection).setVisibility(
                ArcadeGameView.GAME_TETRIS.equals(game) ? View.VISIBLE : View.GONE);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        scoreView = findViewById(R.id.arcadeScoreValue);
        bestView = findViewById(R.id.arcadeBestValue);
        levelView = findViewById(R.id.arcadeLevelValue);
        pauseButton = findViewById(R.id.arcadePauseButton);
        actionButton = findViewById(R.id.arcadeActionButton);
        soundButton = findViewById(R.id.arcadeSoundButton);
        configureActionButton();
        configureSoundButton();
        bestScore = ArcadeGameDataStore.getBestScore(this, game);
        bestView.setText(String.valueOf(bestScore));
        FrameLayout gameContainer = findViewById(R.id.arcadeGameContainer);
        gameView = createGameView();
        gameContainer.addView(gameView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (state != null) {
            Bundle restoredGameState = state.getBundle("arcade_saved_game_state");
            if (state.getBoolean("arcade_pending_restore_choice", false)
                    && restoredGameState != null) {
                pendingSavedGameState = restoredGameState;
                pendingSavedPaused = restoredGameState.getBoolean("activityPaused", false);
                paused = true;
                gameView.configure(this, restoredGameState);
                gameView.pauseGame();
            } else {
                paused = state.getBoolean("arcade_saved_paused", false);
                gameView.configure(this, restoredGameState);
            }
        } else {
            Bundle savedProgress = loadPersistentGameState();
            if (savedProgress != null) {
                pendingSavedGameState = savedProgress;
                pendingSavedPaused = savedProgress.getBoolean("activityPaused", false);
                paused = true;
                gameView.configure(this, savedProgress);
                gameView.pauseGame();
            } else {
                paused = false;
                gameView.configure(this, null);
            }
        }
        updatePauseUi();
        findViewById(R.id.arcadeLeftButton).setOnClickListener(v -> {
            gameView.moveLeft();
            onGameControlUsed();
        });
        findViewById(R.id.arcadeRightButton).setOnClickListener(v -> {
            gameView.moveRight();
            onGameControlUsed();
        });
        findViewById(R.id.arcadeUpButton).setOnClickListener(v -> {
            gameView.moveUp();
            onGameControlUsed();
        });
        findViewById(R.id.arcadeDownButton).setOnClickListener(v -> {
            gameView.moveDown();
            onGameControlUsed();
        });
        if (ArcadeGameView.GAME_SNAKE.equals(game)
                || ArcadeGameView.GAME_RACING.equals(game)
                || ArcadeGameView.GAME_TANK.equals(game)) {
            actionButton.setOnTouchListener((view, event) -> {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    if (ArcadeGameView.GAME_TANK.equals(game)) gameView.action();
                    gameView.setActionHeld(true);
                    if (!ArcadeGameView.GAME_TANK.equals(game)) gameView.setBoost(true);
                    view.setPressed(true);
                    onGameControlUsed();
                    return true;
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    gameView.setActionHeld(false);
                    gameView.setBoost(false);
                    view.setPressed(false);
                    return true;
                }
                return true;
            });
        } else {
            actionButton.setOnClickListener(v -> {
                gameView.action();
                onGameControlUsed();
            });
        }
        findViewById(R.id.arcadeRestartButton).setOnClickListener(v -> restartGame());
        findViewById(R.id.arcadeContinueButton).setOnClickListener(v -> {
            if (paused) togglePause();
        });
        findViewById(R.id.arcadeOverlayRestartButton).setOnClickListener(v -> restartGame());
        pauseButton.setOnClickListener(v -> {
            togglePause();
            onGameControlUsed();
        });
        if (pendingSavedGameState != null) showSavedGameDialog();
    }


    protected int getPauseButtonLabel(boolean isPaused) {
        return isPaused ? R.string.arcade_symbol_resume : R.string.arcade_symbol_pause;
    }

    protected int getPauseButtonDescription(boolean isPaused) {
        return isPaused ? R.string.arcade_resume : R.string.arcade_pause;
    }

    protected void onPauseStateChanged(boolean isPaused) { }

    private void updatePauseUi() {
        pauseButton.setText(getPauseButtonLabel(paused));
        pauseButton.setContentDescription(getText(getPauseButtonDescription(paused)));
        View overlay = findViewById(R.id.arcadePauseOverlay);
        if (overlay != null) overlay.setVisibility(paused ? View.VISIBLE : View.GONE);
        TextView headerState = findViewById(R.id.arcadeHeaderState);
        if (headerState != null) headerState.setText(paused
                ? R.string.arcade_status_paused : R.string.arcade_status_playing);
        TextView caption = findViewById(R.id.arcadePauseCaption);
        if (caption != null) caption.setText(paused ? R.string.arcade_resume : R.string.arcade_pause);
        updatePauseStats();
        onPauseStateChanged(paused);
    }

    private void updatePauseStats() {
        TextView score = findViewById(R.id.arcadePauseScore);
        TextView level = findViewById(R.id.arcadePauseLevel);
        if (score != null) score.setText(getString(R.string.arcade_pause_score_value, getCurrentScore()));
        if (level != null) level.setText(getString(R.string.arcade_pause_level_value, getCurrentLevel()));
    }

    private int currentScore;
    private int currentLevel = 1;
    protected final ArcadeGameView getArcadeGameView() { return gameView; }

    private ArcadeGameView createGameView() {
        if (ArcadeGameView.GAME_TETRIS.equals(game)) return new TetrisGameView(this);
        if (ArcadeGameView.GAME_SNAKE.equals(game)) return new SnakeGameView(this);
        if (ArcadeGameView.GAME_RACING.equals(game)) return new RacingGameView(this);
        if (ArcadeGameView.GAME_TANK.equals(game)) return new TankGameView(this);
        throw new IllegalStateException("Unsupported arcade game");
    }

    private int getCurrentScore() { return currentScore; }
    private int getCurrentLevel() { return currentLevel; }

    private int getGameTitleResource() {
        if (ArcadeGameView.GAME_SNAKE.equals(game)) return R.string.arcade_snake_title;
        if (ArcadeGameView.GAME_RACING.equals(game)) return R.string.arcade_racing_title;
        if (ArcadeGameView.GAME_TANK.equals(game)) return R.string.arcade_tank_title;
        return R.string.arcade_tetris_title;
    }

    private int getGameHintResource() {
        if (ArcadeGameView.GAME_SNAKE.equals(game)) return R.string.arcade_snake_board_hint;
        if (ArcadeGameView.GAME_RACING.equals(game)) return R.string.arcade_racing_board_hint;
        if (ArcadeGameView.GAME_TANK.equals(game)) return R.string.arcade_tank_board_hint;
        return R.string.arcade_tetris_board_hint;
    }

    private String getGameBoardSize() {
        if (ArcadeGameView.GAME_SNAKE.equals(game)) return "14 × 20";
        if (ArcadeGameView.GAME_RACING.equals(game)) return "7 × 14";
        if (ArcadeGameView.GAME_TANK.equals(game)) return "13 × 17";
        return "10 × 20";
    }

    private void configureActionButton() {
        TextView caption = findViewById(R.id.arcadeActionCaption);
        if (ArcadeGameView.GAME_TANK.equals(game)) {
            actionButton.setText("●");
            actionButton.setContentDescription(getString(R.string.arcade_fire));
            caption.setText(R.string.arcade_action_fire);
        } else if (ArcadeGameView.GAME_TETRIS.equals(game)) {
            actionButton.setText("↻");
            actionButton.setContentDescription(getString(R.string.arcade_rotate));
            caption.setText(R.string.arcade_action_rotate);
        } else {
            actionButton.setText("»");
            actionButton.setContentDescription(getString(R.string.arcade_accelerate));
            caption.setText(R.string.arcade_action_boost);
        }
    }

    private void configureSoundButton() {
        soundEnabled = getSharedPreferences("arcade_" + game + "_preferences", MODE_PRIVATE)
                .getBoolean("sound_enabled", false);
        updateSoundButton();
        if (soundButton == null) return;
        soundButton.setOnClickListener(v -> {
            soundEnabled = !soundEnabled;
            getSharedPreferences("arcade_" + game + "_preferences", MODE_PRIVATE).edit()
                    .putBoolean("sound_enabled", soundEnabled).apply();
            updateSoundButton();
            if (soundEnabled) playTone(ToneGenerator.TONE_PROP_ACK, 100);
        });
    }

    private void updateSoundButton() {
        if (soundButton == null) return;
        soundButton.setAlpha(soundEnabled ? 1f : .48f);
        soundButton.setContentDescription(getString(soundEnabled
                ? R.string.arcade_sound_on : R.string.arcade_sound_off));
    }

    protected void onGameControlUsed() {
        if (soundEnabled) playTone(ToneGenerator.TONE_PROP_BEEP, 45);
    }

    private void playTone(int tone, int durationMs) {
        if (!soundEnabled) return;
        try {
            if (toneGenerator == null) toneGenerator = new ToneGenerator(AudioManager.STREAM_MUSIC, 36);
            toneGenerator.startTone(tone, durationMs);
        } catch (RuntimeException ignored) {
            if (toneGenerator != null) {
                try { toneGenerator.release(); } catch (RuntimeException ignoredRelease) { }
                toneGenerator = null;
            }
        }
    }


    private void showSavedGameDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.arcade_saved_game_title)
                .setMessage(R.string.arcade_saved_game_message)
                .setPositiveButton(R.string.arcade_continue_game, (dialog, which) -> {
                    paused = pendingSavedPaused;
                    pendingSavedGameState = null;
                    updatePauseUi();
                    if (paused) gameView.pauseGame();
                    else gameView.resumeGame();
                })
                .setNegativeButton(R.string.arcade_new_game, (dialog, which) -> {
                    pendingSavedGameState = null;
                    clearPersistentGameState();
                    paused = false;
                    updatePauseUi();
                    gameView.restartGame();
                })
                .setCancelable(false)
                .show();
    }

    private void togglePause() {
        paused = !paused;
        if (paused) gameView.setBoost(false);
        if (paused) gameView.pauseGame();
        else gameView.resumeGame();
        updatePauseUi();
        if (paused) persistGameState();
    }

    private void restartGame() {
        if (gameView != null) gameView.setBoost(false);
        paused = false;
        gameOverDialogShown = false;
        pendingSavedGameState = null;
        clearPersistentGameState();
        updatePauseUi();
        gameView.restartGame();
        onGameControlUsed();
    }

    @Override
    public void onScoreChanged(int score, int level) {
        currentScore = score;
        currentLevel = level;
        scoreView.setText(String.valueOf(score));
        levelView.setText(String.valueOf(level));
        updatePauseStats();
        if (score > bestScore) {
            bestScore = score;
            ArcadeGameDataStore.setBestScore(this, game, bestScore);
            bestView.setText(String.valueOf(bestScore));
        }
    }

    @Override
    public void onGameOver(int score) {
        clearPersistentGameState();
        pendingSavedGameState = null;
        if (gameOverDialogShown || isFinishing()) return;
        gameOverDialogShown = true;
        pauseButton.setText(getPauseButtonLabel(true));
        pauseButton.setContentDescription(getText(getPauseButtonDescription(true)));
        new AlertDialog.Builder(this)
                .setTitle(R.string.arcade_game_over)
                .setMessage(getString(R.string.arcade_final_score, score))
                .setPositiveButton(R.string.arcade_play_again, (dialog, which) -> restartGame())
                .setNegativeButton(R.string.arcade_exit, (dialog, which) -> finish())
                .setOnCancelListener(dialog -> gameOverDialogShown = false)
                .show();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        Bundle gameState = new Bundle();
        if (gameView != null) gameView.saveGameState(gameState);
        if (pendingSavedGameState != null) {
            gameState.putBoolean("activityPaused", pendingSavedPaused);
        }
        outState.putBundle("arcade_saved_game_state", gameState);
        outState.putBoolean("arcade_saved_paused", paused);
        outState.putBoolean("arcade_pending_restore_choice", pendingSavedGameState != null);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (gameView != null && !paused) gameView.resumeGame();
    }

    @Override
    protected void onPause() {
        if (gameView != null) {
            gameView.pauseGame();
            persistGameState();
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (gameView != null) persistGameState();
        super.onStop();
    }

    private void persistGameState() {
        if (gameView == null) return;
        if (!gameView.hasActiveGame()) {
            clearPersistentGameState();
            return;
        }

        Bundle progress = new Bundle();
        gameView.saveGameState(progress);
        progress.putInt("saveVersion", SAVE_VERSION);
        progress.putString("savedGame", game);
        progress.putBoolean("activityPaused", pendingSavedGameState != null
                ? pendingSavedPaused : paused);

        try {
            String encoded = encodeGameState(progress);
            ArcadeGameDataStore.saveProgress(this, game, encoded);
        } catch (JSONException | RuntimeException exception) {
            clearPersistentGameState();
        }
    }

    private Bundle loadPersistentGameState() {
        String encoded = ArcadeGameDataStore.getSavedProgress(this, game);
        if (encoded == null || encoded.isEmpty()) return null;

        try {
            JSONObject json = new JSONObject(encoded);
            Bundle progress = decodeGameState(json);
            if (progress.getInt("saveVersion", -1) != SAVE_VERSION
                    || !game.equals(progress.getString("savedGame"))
                    || !progress.containsKey("score")
                    || !progress.containsKey("level")) {
                clearPersistentGameState();
                return null;
            }
            return progress;
        } catch (JSONException | RuntimeException exception) {
            clearPersistentGameState();
            return null;
        }
    }

    private String encodeGameState(Bundle state) throws JSONException {
        JSONObject json = new JSONObject();
        for (String key : state.keySet()) {
            Object value = state.get(key);
            if (value instanceof int[]) {
                JSONArray array = new JSONArray();
                for (int item : (int[]) value) array.put(item);
                json.put(key, array);
            } else if (value instanceof Integer || value instanceof Boolean
                    || value instanceof String || value instanceof Long
                    || value instanceof Double) {
                json.put(key, value);
            } else {
                throw new JSONException("Unsupported saved game state value");
            }
        }
        return json.toString();
    }

    private Bundle decodeGameState(JSONObject json) throws JSONException {
        Bundle progress = new Bundle();
        Iterator<String> keys = json.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = json.get(key);
            if (value instanceof JSONArray) {
                JSONArray array = (JSONArray) value;
                if (array.length() > 10000) throw new JSONException("Saved game array is too large");
                int[] items = new int[array.length()];
                for (int i = 0; i < array.length(); i++) items[i] = array.getInt(i);
                progress.putIntArray(key, items);
            } else if (value instanceof Integer) {
                progress.putInt(key, (Integer) value);
            } else if (value instanceof Long) {
                progress.putLong(key, (Long) value);
            } else if (value instanceof Double) {
                progress.putDouble(key, (Double) value);
            } else if (value instanceof Boolean) {
                progress.putBoolean(key, (Boolean) value);
            } else if (value instanceof String) {
                progress.putString(key, (String) value);
            } else {
                throw new JSONException("Unsupported saved game state value");
            }
        }
        return progress;
    }

    private void clearPersistentGameState() {
        ArcadeGameDataStore.clearProgress(this, game);
    }

    @Override
    protected void onDestroy() {
        if (gameView != null) gameView.setActionHeld(false);
        if (toneGenerator != null) {
            try { toneGenerator.release(); } catch (RuntimeException ignored) { }
            toneGenerator = null;
        }
        super.onDestroy();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
