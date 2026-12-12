package wallet.games;

import android.os.Bundle;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.widget.Toolbar;

import wallet.main.R;
import wallet.ui.BaseActivity;

/** Native offline farming mini-game, adapted from the 2D farming sample mechanics. */
public final class FarmGameActivity extends BaseActivity implements FarmGameView.Listener {
    private static final String GAME_KEY = "farm_game";

    private FarmGameView farmView;
    private TextView harvestView;
    private TextView weatherView;
    private Button wheatButton;
    private Button riceButton;
    private Button bananaButton;
    private Button waterButton;
    private Button harvestButton;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_game_farm);

        Toolbar toolbar = findViewById(R.id.farmGameToolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        toolbar.setNavigationOnClickListener(view -> finish());

        harvestView = findViewById(R.id.farmHarvestValue);
        weatherView = findViewById(R.id.farmWeatherValue);
        farmView = findViewById(R.id.farmGameView);
        farmView.setListener(this);
        if (state != null) {
            String saved = state.getString("farm_state");
            if (saved != null) farmView.restoreState(saved);
        } else {
            farmView.restoreState(ArcadeGameDataStore.getSavedProgress(this, GAME_KEY));
        }

        wheatButton = findViewById(R.id.farmWheatButton);
        riceButton = findViewById(R.id.farmRiceButton);
        bananaButton = findViewById(R.id.farmBananaButton);
        waterButton = findViewById(R.id.farmWaterButton);
        harvestButton = findViewById(R.id.farmHarvestButton);

        wheatButton.setOnClickListener(view -> selectTool(FarmGameView.ACTION_WHEAT));
        riceButton.setOnClickListener(view -> selectTool(FarmGameView.ACTION_RICE));
        bananaButton.setOnClickListener(view -> selectTool(FarmGameView.ACTION_BANANA));
        waterButton.setOnClickListener(view -> selectTool(FarmGameView.ACTION_WATER));
        harvestButton.setOnClickListener(view -> selectTool(FarmGameView.ACTION_HARVEST));
        selectTool(FarmGameView.ACTION_WHEAT);
    }

    private void selectTool(int action) {
        farmView.setSelectedAction(action);
        setSelected(wheatButton, action == FarmGameView.ACTION_WHEAT);
        setSelected(riceButton, action == FarmGameView.ACTION_RICE);
        setSelected(bananaButton, action == FarmGameView.ACTION_BANANA);
        setSelected(waterButton, action == FarmGameView.ACTION_WATER);
        setSelected(harvestButton, action == FarmGameView.ACTION_HARVEST);
    }

    private static void setSelected(Button button, boolean selected) {
        button.setSelected(selected);
        button.setAlpha(selected ? 1f : .72f);
    }

    @Override public void onFarmStateChanged(String weather, int wheat, int rice, int banana) {
        harvestView.setText(getString(R.string.arcade_farm_harvest_summary,
                wheat, rice, banana));
        weatherView.setText(weather.equals("rain")
                ? R.string.arcade_farm_weather_rain : R.string.arcade_farm_weather_sunny);
    }

    private void persistProgress() {
        if (farmView != null) {
            ArcadeGameDataStore.saveProgress(this, GAME_KEY, farmView.saveState());
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (farmView != null) farmView.startUpdates();
    }

    @Override protected void onPause() {
        if (farmView != null) {
            persistProgress();
            farmView.stopUpdates();
        }
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        if (farmView != null) outState.putString("farm_state", farmView.saveState());
        super.onSaveInstanceState(outState);
    }
}
