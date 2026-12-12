package wallet.games;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import wallet.main.R;

/** Tetris-specific preview wiring inside the shared handheld game shell. */
public final class TetrisActivity extends ArcadeGameBaseActivity {
    @Override
    protected String getGameKey() {
        return ArcadeGameView.GAME_TETRIS;
    }


    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        TetrisGameView gameView = (TetrisGameView) getArcadeGameView();
        TetrisNextPieceView preview = findViewById(R.id.arcadeNextPieceView);
        View statusPanel = findViewById(R.id.arcadeInfoPanel);
        gameView.setNextPieceView(preview);
        gameView.addOnLayoutChangeListener((view, left, top, right, bottom,
                                            oldLeft, oldTop, oldRight, oldBottom) ->
                syncPreviewWithPlayfield(gameView, preview, statusPanel));
        gameView.post(() -> syncPreviewWithPlayfield(gameView, preview, statusPanel));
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
}
