package wallet.games;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.widget.Toolbar;

import wallet.main.R;
import wallet.ui.BaseActivity;

/** Offline tree-growing game with local time-based progression. */
public final class GardenGameActivity extends BaseActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            refreshScreen();
            handler.postDelayed(this, 1000L);
        }
    };

    private GardenPlantView plantView;
    private TextView stageText;
    private TextView progressText;
    private TextView seedsText;
    private TextView harvestsText;
    private TextView timerText;
    private TextView hintText;
    private ProgressBar growthProgress;
    private Button plantButton;
    private Button waterButton;
    private Button harvestButton;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_game_garden);

        Toolbar toolbar = findViewById(R.id.gardenToolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        toolbar.setNavigationOnClickListener(view -> finish());

        plantView = findViewById(R.id.gardenPlantView);
        stageText = findViewById(R.id.gardenStageText);
        progressText = findViewById(R.id.gardenProgressText);
        seedsText = findViewById(R.id.gardenSeedsText);
        harvestsText = findViewById(R.id.gardenHarvestsText);
        timerText = findViewById(R.id.gardenTimerText);
        hintText = findViewById(R.id.gardenHintText);
        growthProgress = findViewById(R.id.gardenGrowthProgress);
        plantButton = findViewById(R.id.gardenPlantButton);
        waterButton = findViewById(R.id.gardenWaterButton);
        harvestButton = findViewById(R.id.gardenHarvestButton);

        plantButton.setOnClickListener(view -> {
            GardenGameStore.plant(this, System.currentTimeMillis());
            refreshScreen();
        });
        waterButton.setOnClickListener(view -> {
            GardenGameStore.water(this, System.currentTimeMillis());
            refreshScreen();
        });
        harvestButton.setOnClickListener(view -> {
            GardenGameStore.harvest(this, System.currentTimeMillis());
            refreshScreen();
        });
        refreshScreen();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(refreshTask);
        handler.post(refreshTask);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refreshTask);
        super.onPause();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void refreshScreen() {
        long now = System.currentTimeMillis();
        GardenGameStore.State state = GardenGameStore.load(this);
        boolean planted = state.isPlanted();
        int stage = state.stageAt(now);
        int percent = state.progressPercent(now);
        boolean mature = planted && state.growthAt(now) >= GardenGameStore.MATURE_AT_MS;

        plantView.setPlantState(planted, stage, percent);
        stageText.setText(stageLabel(stage));
        progressText.setText(getString(R.string.garden_progress_value, percent));
        growthProgress.setProgress(percent);
        seedsText.setText(getString(R.string.garden_seed_count, state.seeds));
        harvestsText.setText(getString(R.string.garden_harvest_count, state.harvests));

        plantButton.setEnabled(!planted && state.seeds > 0);
        waterButton.setEnabled(state.canWater(now));
        harvestButton.setEnabled(mature);

        if (!planted) {
            timerText.setText(R.string.garden_timer_not_planted);
            hintText.setText(state.seeds > 0
                    ? R.string.garden_hint_unplanted : R.string.garden_hint_no_seeds);
        } else if (mature) {
            timerText.setText(R.string.garden_timer_ready);
            hintText.setText(R.string.garden_hint_ready);
        } else {
            timerText.setText(getString(R.string.garden_time_remaining,
                    formatDuration(state.remainingToMature(now))));
            if (state.canWater(now)) {
                hintText.setText(R.string.garden_hint_water_ready);
            } else {
                hintText.setText(getString(R.string.garden_hint_water_cooldown,
                        formatDuration(state.waterCooldownRemaining(now))));
            }
        }

        if (!state.canWater(now) && planted && !mature) {
            waterButton.setText(getString(R.string.garden_water_cooldown_button,
                    formatDuration(state.waterCooldownRemaining(now))));
        } else {
            waterButton.setText(R.string.garden_water_button);
        }
    }

    private int stageLabel(int stage) {
        switch (stage) {
            case 1: return R.string.garden_stage_seed;
            case 2: return R.string.garden_stage_sprout;
            case 3: return R.string.garden_stage_young;
            case 4: return R.string.garden_stage_growing;
            case 5: return R.string.garden_stage_mature;
            default: return R.string.garden_stage_empty;
        }
    }

    private String formatDuration(long millis) {
        long totalSeconds = Math.max(0L, (millis + 999L) / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return getString(R.string.garden_duration_hours, hours, minutes);
        }
        return getString(R.string.garden_duration_minutes, minutes, seconds);
    }
}
