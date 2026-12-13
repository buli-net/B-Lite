package wallet.classicgames;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import wallet.main.R;
import wallet.ui.BaseActivity;

import java.util.Arrays;
import java.util.List;

/** Entry screen for the classic handheld mini-game collection. */
public final class ClassicGamesActivity extends BaseActivity {
    private static final List<ClassicGameInfo> GAMES = Arrays.asList(
            new ClassicGameInfo("snake", R.string.classic_game_snake, R.string.classic_game_snake_description, R.string.classic_category_arcade, 1),
            new ClassicGameInfo("block", R.string.classic_game_block, R.string.classic_game_block_description, R.string.classic_category_puzzle, 2),
            new ClassicGameInfo("paddle", R.string.classic_game_paddle, R.string.classic_game_paddle_description, R.string.classic_category_arcade, 3),
            new ClassicGameInfo("mines", R.string.classic_game_mines, R.string.classic_game_mines_description, R.string.classic_category_puzzle, 4),
            new ClassicGameInfo("brick", R.string.classic_game_brick, R.string.classic_game_brick_description, R.string.classic_category_arcade, 5),
            new ClassicGameInfo("traffic", R.string.classic_game_traffic, R.string.classic_game_traffic_description, R.string.classic_category_racing, 6),
            new ClassicGameInfo("defender", R.string.classic_game_defender, R.string.classic_game_defender_description, R.string.classic_category_arcade, 7),
            new ClassicGameInfo("four", R.string.classic_game_four, R.string.classic_game_four_description, R.string.classic_category_board, 8)
    );

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_classic_games);
        Toolbar toolbar = findViewById(R.id.toolbarClassicGames);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(R.string.classic_games_menu);
        }
        RecyclerView list = findViewById(R.id.classicGamesList);
        list.setLayoutManager(new GridLayoutManager(this, 2));
        list.setHasFixedSize(true);
        list.setAdapter(new ClassicGameCatalogAdapter(GAMES, this::openGame));
    }

    private void openGame(ClassicGameInfo game) {
        Intent intent = new Intent(this, ClassicGameActivity.class);
        intent.putExtra(ClassicGameActivity.EXTRA_GAME_ID, game.id);
        startActivity(intent);
    }

    @Override
    public boolean onSupportNavigateUp() {
        finish();
        return true;
    }
}
