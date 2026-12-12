package wallet.games;

import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import wallet.main.R;

/** Dedicated offline tetris game screen. */
public final class TetrisActivity extends ArcadeGameBaseActivity {
    private static final String PREFS_TETRIS = "arcade_tetris_preferences";
    private static final String PREF_SOUND_ENABLED = "sound_enabled";

    private int currentScore;
    private int currentLevel = 1;
    private boolean soundEnabled;
    private ToneGenerator toneGenerator;
    private Button soundButton;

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
        TextView headerStatus = findViewById(R.id.tetrisHeaderState);
        if (headerStatus != null) {
            headerStatus.setText(isPaused
                    ? R.string.arcade_tetris_paused : R.string.arcade_tetris_playing);
        }
        TextView pauseCaption = findViewById(R.id.tetrisPauseCaption);
        if (pauseCaption != null) {
            pauseCaption.setText(isPaused ? R.string.arcade_resume : R.string.arcade_pause);
        }
        updatePauseStats();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        SharedPreferences preferences = getSharedPreferences(PREFS_TETRIS, MODE_PRIVATE);
        soundEnabled = preferences.getBoolean(PREF_SOUND_ENABLED, false);
        soundButton = findViewById(R.id.tetrisSoundButton);
        updateSoundButton();
        if (soundButton != null) soundButton.setOnClickListener(v -> toggleSound());

        TetrisGameView gameView = findViewById(R.id.arcadeGameView);
        TetrisNextPieceView preview = findViewById(R.id.tetrisNextPieceView);
        View statusPanel = findViewById(R.id.tetrisStatusPanel);
        if (gameView != null) {
            gameView.setNextPieceView(preview);
            gameView.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                oldLeft, oldTop, oldRight, oldBottom) ->
                    syncPreviewWithPlayfield(gameView, preview, statusPanel));
            gameView.post(() -> syncPreviewWithPlayfield(gameView, preview, statusPanel));
        }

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

    private void syncPreviewWithPlayfield(TetrisGameView gameView,
                                          TetrisNextPieceView preview,
                                          View statusPanel) {
        if (gameView == null || preview == null || statusPanel == null) return;
        float cellSize = gameView.getBoardCellSizePx();
        if (cellSize <= 0f) return;

        preview.setCellSizePx(cellSize);
        ViewGroup.LayoutParams previewParams = preview.getLayoutParams();
        int previewHeight = Math.round(cellSize * 4f + dp(8f));
        if (previewParams != null && previewParams.height != previewHeight) {
            previewParams.height = previewHeight;
            preview.setLayoutParams(previewParams);
        }

        int topInset = Math.max(0, Math.round(gameView.getBoardTopOffsetPx()));
        int left = statusPanel.getPaddingLeft();
        int right = statusPanel.getPaddingRight();
        int bottom = statusPanel.getPaddingBottom();
        if (statusPanel.getPaddingTop() != topInset) {
            statusPanel.setPadding(left, topInset, right, bottom);
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private void toggleSound() {
        soundEnabled = !soundEnabled;
        getSharedPreferences(PREFS_TETRIS, MODE_PRIVATE).edit()
                .putBoolean(PREF_SOUND_ENABLED, soundEnabled)
                .apply();
        updateSoundButton();
        if (soundEnabled) playTone(ToneGenerator.TONE_PROP_ACK, 110);
    }

    private void updateSoundButton() {
        if (soundButton == null) return;
        soundButton.setAlpha(soundEnabled ? 1f : 0.48f);
        soundButton.setContentDescription(getString(soundEnabled
                ? R.string.arcade_sound_on : R.string.arcade_sound_off));
    }

    @Override
    protected void onGameControlUsed() {
        if (soundEnabled) playTone(ToneGenerator.TONE_PROP_BEEP, 55);
    }

    private void playTone(int tone, int durationMs) {
        if (!soundEnabled) return;
        try {
            if (toneGenerator == null) {
                toneGenerator = new ToneGenerator(AudioManager.STREAM_MUSIC, 42);
            }
            toneGenerator.startTone(tone, durationMs);
        } catch (RuntimeException ignored) {
            if (toneGenerator != null) {
                try { toneGenerator.release(); } catch (RuntimeException ignoredRelease) { }
                toneGenerator = null;
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (toneGenerator != null) {
            try {
                toneGenerator.release();
            } catch (RuntimeException ignored) { }
            toneGenerator = null;
        }
        super.onDestroy();
    }

    @Override
    public void onScoreChanged(int score, int level) {
        int previousScore = currentScore;
        super.onScoreChanged(score, level);
        if (soundEnabled && score - previousScore >= 100) {
            playTone(ToneGenerator.TONE_PROP_ACK, 145);
        }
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
