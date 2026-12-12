package wallet.games;

/** Dedicated offline snake game screen. */
public final class SnakeActivity extends ArcadeGameBaseActivity {
    @Override
    protected String getGameKey() {
        return ArcadeGameView.GAME_SNAKE;
    }

}
