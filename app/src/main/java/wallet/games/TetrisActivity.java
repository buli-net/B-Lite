package wallet.games;

/** Dedicated offline tetris game screen. */
public final class TetrisActivity extends ArcadeGameBaseActivity {
    @Override
    protected String getGameKey() {
        return ArcadeGameView.GAME_TETRIS;
    }

}
