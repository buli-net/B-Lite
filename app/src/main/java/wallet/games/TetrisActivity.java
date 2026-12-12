package wallet.games;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import wallet.main.R;

/** Dedicated offline tetris game screen. */
public final class TetrisActivity extends ArcadeGameBaseActivity {
    private int currentScore;
    private int currentLevel = 1;

    @Override
    protected String getGameKey() {
        return ArcadeGameView.GAME_TETRIS;
    }

    @Override
    protected int getGameLayout() {
        return R.layout.activity_game_tetris;
    }

    @Override
    protected int getPauseButtonLabel(boolean isPaused) {
        return isPaused ? R.string.arcade_symbol_resume : R.string.arcade_symbol_pause;
    }

    @Override
    protected int getPauseButtonDescription(boolean isPaused) {
        return isPaused ? R.string.arcade_resume : R.string.arcade_pause;
    }

    @Override
    protected void onPauseStateChanged(boolean isPaused) {
        View overlay = findViewById(R.id.tetrisPauseOverlay);
        if (overlay != null) overlay.setVisibility(isPaused ? View.VISIBLE : View.GONE);
        updatePauseStats();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        TetrisGameView gameView = findViewById(R.id.arcadeGameView);
        TetrisNextPieceView preview = findViewById(R.id.tetrisNextPieceView);
        if (gameView != null) gameView.setNextPieceView(preview);

        Button continueButton = findViewById(R.id.tetrisContinueButton);
        Button restartButton = findViewById(R.id.tetrisOverlayRestartButton);
        View pauseButton = findViewById(R.id.arcadePauseButton);
        View bottomRestartButton = findViewById(R.id.arcadeRestartButton);
        if (continueButton != null && pauseButton != null) {
            continueButton.setOnClickListener(v -> pauseButton.performClick());
        }
        if (restartButton != null && bottomRestartButton != null) {
            restartButton.setOnClickListener(v -> bottomRestartButton.performClick());
        }
        updatePauseStats();
    }

    @Override
    public void onScoreChanged(int score, int level) {
        super.onScoreChanged(score, level);
        currentScore = score;
        currentLevel = level;
        updatePauseStats();
    }

    private void updatePauseStats() {
        TextView score = findViewById(R.id.tetrisPauseScore);
        TextView level = findViewById(R.id.tetrisPauseLevel);
        if (score != null) score.setText(getString(R.string.arcade_score, currentScore));
        if (level != null) level.setText(getString(R.string.arcade_level, currentLevel));
    }
}
