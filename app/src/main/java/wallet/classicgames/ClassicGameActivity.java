package wallet.classicgames;

import android.os.Bundle;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.widget.Toolbar;

import wallet.main.R;
import wallet.ui.BaseActivity;

/** Shared, theme-aware play screen for every game in the classic collection. */
public final class ClassicGameActivity extends BaseActivity {
    public static final String EXTRA_GAME_ID = "classic_game_id";

    private ClassicGameEngineView gameView;
    private TextView scoreView;
    private TextView bestView;
    private TextView levelView;
    private Button pauseButton;
    private boolean manuallyPaused;
    private String gameId;
    private int bestScore;
    private int displayedScore = Integer.MIN_VALUE;
    private int displayedLevel = Integer.MIN_VALUE;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        gameId = getIntent().getStringExtra(EXTRA_GAME_ID);
        if (!isSupportedGame(gameId)) {
            finish();
            return;
        }
        setContentView(R.layout.activity_classic_game);
        Toolbar toolbar = findViewById(R.id.toolbarClassicGame);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(getGameTitle(gameId));
        }

        gameView = findViewById(R.id.classicGameBoard);
        scoreView = findViewById(R.id.classicGameScore);
        bestView = findViewById(R.id.classicGameBest);
        levelView = findViewById(R.id.classicGameLevel);
        pauseButton = findViewById(R.id.classicGamePause);
        bestScore = ClassicGameDataStore.getBestScore(this, gameId);
        bestView.setText(getString(R.string.classic_best_score_value, bestScore));

        gameView.setStatsListener((score, level, gameOver) -> {
            if (score != displayedScore) {
                displayedScore = score;
                scoreView.setText(getString(R.string.classic_score_value, score));
                bestScore = ClassicGameDataStore.recordScore(this, gameId, score);
                bestView.setText(getString(R.string.classic_best_score_value, bestScore));
            }
            if (level != displayedLevel) {
                displayedLevel = level;
                levelView.setText(getString(R.string.classic_level_value, level));
            }
            pauseButton.setEnabled(!gameOver);
            if (gameOver) {
                manuallyPaused = false;
                pauseButton.setText(R.string.classic_pause);
            }
        });
        gameView.startGame(gameId);
        bindControls();
    }

    private void bindControls() {
        findViewById(R.id.classicControlUp).setOnClickListener(v -> gameView.pressControl(ClassicGameEngineView.UP));
        findViewById(R.id.classicControlDown).setOnClickListener(v -> gameView.pressControl(ClassicGameEngineView.DOWN));
        findViewById(R.id.classicControlLeft).setOnClickListener(v -> gameView.pressControl(ClassicGameEngineView.LEFT));
        findViewById(R.id.classicControlRight).setOnClickListener(v -> gameView.pressControl(ClassicGameEngineView.RIGHT));
        findViewById(R.id.classicButtonA).setOnClickListener(v -> gameView.pressControl(ClassicGameEngineView.BUTTON_A));
        findViewById(R.id.classicButtonB).setOnClickListener(v -> gameView.pressControl(ClassicGameEngineView.BUTTON_B));
        pauseButton.setOnClickListener(v -> {
            manuallyPaused = !manuallyPaused;
            gameView.setPaused(manuallyPaused);
            pauseButton.setText(manuallyPaused ? R.string.classic_resume : R.string.classic_pause);
        });
        findViewById(R.id.classicGameRestart).setOnClickListener(v -> {
            manuallyPaused = false;
            pauseButton.setText(R.string.classic_pause);
            pauseButton.setEnabled(true);
            gameView.restartGame();
        });
    }

    private boolean isSupportedGame(String id) {
        return "snake".equals(id) || "block".equals(id) || "paddle".equals(id)
                || "mines".equals(id) || "brick".equals(id) || "traffic".equals(id)
                || "defender".equals(id) || "four".equals(id);
    }

    private int getGameTitle(String id) {
        switch (id) {
            case "snake": return R.string.classic_game_snake;
            case "block": return R.string.classic_game_block;
            case "paddle": return R.string.classic_game_paddle;
            case "mines": return R.string.classic_game_mines;
            case "brick": return R.string.classic_game_brick;
            case "traffic": return R.string.classic_game_traffic;
            case "defender": return R.string.classic_game_defender;
            default: return R.string.classic_game_four;
        }
    }

    @Override protected void onPause() {
        if (gameView != null) gameView.setPaused(true);
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (gameView != null && !manuallyPaused) gameView.setPaused(false);
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
