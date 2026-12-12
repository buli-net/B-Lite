package wallet.games;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.LayoutInflater;
import android.widget.Button;
import android.widget.PopupWindow;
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

    private PopupWindow actionPopup;
    private TextView popupMessage;
    private Button popupPlantButton;
    private Button popupWaterButton;
    private Button popupHarvestButton;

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

        // Short tap makes the plant react with a brief stem/leaf spring animation.
        // Long press is consumed separately and opens the game-style dialogue.
        plantView.setOnClickListener(view -> plantView.playTapEffect());
        plantView.setOnLongClickListener(view -> {
            showGardenActions();
            return true;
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
        dismissActionPopup();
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

    private void showGardenActions() {
        ensureActionPopup();
        refreshPopupContent();

        int popupWidth = getResources().getDisplayMetrics().widthPixels - dp(32);
        popupWidth = Math.max(dp(280), popupWidth);
        actionPopup.setWidth(popupWidth);
        actionPopup.setHeight(ViewGroup.LayoutParams.WRAP_CONTENT);

        View content = actionPopup.getContentView();
        content.measure(
                View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int[] location = new int[2];
        plantView.getLocationInWindow(location);
        int y = location[1] + plantView.getHeight() - content.getMeasuredHeight() - dp(14);
        y = Math.max(location[1] + dp(12), y);

        if (actionPopup.isShowing()) actionPopup.dismiss();
        actionPopup.showAtLocation(plantView,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, y);
    }

    private void ensureActionPopup() {
        if (actionPopup != null) return;

        View content = LayoutInflater.from(this).inflate(R.layout.popup_garden_actions, null, false);
        popupMessage = content.findViewById(R.id.gardenPopupMessage);
        popupPlantButton = content.findViewById(R.id.gardenPopupPlantButton);
        popupWaterButton = content.findViewById(R.id.gardenPopupWaterButton);
        popupHarvestButton = content.findViewById(R.id.gardenPopupHarvestButton);
        View closeButton = content.findViewById(R.id.gardenPopupClose);

        popupPlantButton.setOnClickListener(view -> {
            GardenGameStore.plant(this, System.currentTimeMillis());
            refreshScreen();
        });
        popupWaterButton.setOnClickListener(view -> {
            GardenGameStore.water(this, System.currentTimeMillis());
            refreshScreen();
        });
        popupHarvestButton.setOnClickListener(view -> {
            GardenGameStore.harvest(this, System.currentTimeMillis());
            refreshScreen();
        });
        closeButton.setOnClickListener(view -> dismissActionPopup());

        actionPopup = new PopupWindow(content, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, true);
        actionPopup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        actionPopup.setOutsideTouchable(true);
        actionPopup.setTouchable(true);
        actionPopup.setClippingEnabled(true);
        actionPopup.setElevation(dp(12));
    }

    private void refreshPopupContent() {
        if (popupMessage == null) return;
        long now = System.currentTimeMillis();
        GardenGameStore.State state = GardenGameStore.load(this);
        boolean planted = state.isPlanted();
        boolean mature = planted && state.growthAt(now) >= GardenGameStore.MATURE_AT_MS;

        if (!planted) {
            popupMessage.setText(state.seeds > 0
                    ? R.string.garden_popup_empty
                    : R.string.garden_popup_no_seeds);
        } else if (mature) {
            popupMessage.setText(R.string.garden_popup_ready);
        } else if (state.canWater(now)) {
            popupMessage.setText(R.string.garden_popup_growing);
        } else {
            popupMessage.setText(getString(R.string.garden_popup_water_cooldown,
                    formatDuration(state.waterCooldownRemaining(now))));
        }

        popupPlantButton.setEnabled(!planted && state.seeds > 0);
        popupWaterButton.setEnabled(state.canWater(now));
        popupHarvestButton.setEnabled(mature);
        // Keep the action label compact; the dialogue message carries any cooldown.
        popupWaterButton.setText(R.string.garden_water_button);
    }

    private void dismissActionPopup() {
        if (actionPopup != null && actionPopup.isShowing()) actionPopup.dismiss();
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

        if (!planted) {
            timerText.setText(R.string.garden_timer_not_planted);
        } else if (mature) {
            timerText.setText(R.string.garden_timer_ready);
        } else {
            timerText.setText(getString(R.string.garden_time_remaining,
                    formatDuration(state.remainingToMature(now))));
        }
        hintText.setText(R.string.garden_hint_hold_for_actions);
        if (actionPopup != null && actionPopup.isShowing()) refreshPopupContent();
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

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                value, getResources().getDisplayMetrics()));
    }
}
