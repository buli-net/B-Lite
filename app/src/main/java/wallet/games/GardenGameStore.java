package wallet.games;

import android.content.Context;
import android.content.SharedPreferences;

/** Local, offline progression data for the tree-growing game. */
final class GardenGameStore {
    static final long SPROUT_AT_MS = 1L * 60L * 1000L;
    static final long YOUNG_AT_MS = 5L * 60L * 1000L;
    static final long GROWING_AT_MS = 15L * 60L * 1000L;
    static final long MATURE_AT_MS = 30L * 60L * 1000L;
    static final long WATER_COOLDOWN_MS = 5L * 60L * 1000L;
    static final long WATER_GROWTH_BONUS_MS = 2L * 60L * 1000L;
    static final int STARTING_SEEDS = 3;

    private static final String PREFS = "garden_game_state_v1";
    private static final String KEY_SEEDS = "seeds";
    private static final String KEY_HARVESTS = "harvests";
    private static final String KEY_PLANTED_AT = "planted_at";
    private static final String KEY_GROWTH_BONUS = "growth_bonus";
    private static final String KEY_LAST_WATERED = "last_watered";

    static final class State {
        final int seeds;
        final int harvests;
        final long plantedAt;
        final long growthBonus;
        final long lastWatered;

        State(int seeds, int harvests, long plantedAt, long growthBonus, long lastWatered) {
            this.seeds = Math.max(0, seeds);
            this.harvests = Math.max(0, harvests);
            this.plantedAt = Math.max(0L, plantedAt);
            this.growthBonus = Math.max(0L, growthBonus);
            this.lastWatered = Math.max(0L, lastWatered);
        }

        boolean isPlanted() {
            return plantedAt > 0L;
        }

        long growthAt(long now) {
            if (!isPlanted()) return 0L;
            long elapsed = Math.max(0L, now - plantedAt);
            return Math.min(MATURE_AT_MS, elapsed + growthBonus);
        }

        int stageAt(long now) {
            if (!isPlanted()) return 0;
            long growth = growthAt(now);
            if (growth < SPROUT_AT_MS) return 1;
            if (growth < YOUNG_AT_MS) return 2;
            if (growth < GROWING_AT_MS) return 3;
            if (growth < MATURE_AT_MS) return 4;
            return 5;
        }

        int progressPercent(long now) {
            if (!isPlanted()) return 0;
            return (int) Math.min(100L, growthAt(now) * 100L / MATURE_AT_MS);
        }

        long remainingToMature(long now) {
            return Math.max(0L, MATURE_AT_MS - growthAt(now));
        }

        boolean canWater(long now) {
            if (!isPlanted() || growthAt(now) >= MATURE_AT_MS) return false;
            return lastWatered <= 0L || now - lastWatered >= WATER_COOLDOWN_MS;
        }

        long waterCooldownRemaining(long now) {
            if (lastWatered <= 0L) return 0L;
            return Math.max(0L, WATER_COOLDOWN_MS - Math.max(0L, now - lastWatered));
        }
    }

    private GardenGameStore() { }

    static State load(Context context) {
        SharedPreferences prefs = prefs(context);
        return new State(
                prefs.getInt(KEY_SEEDS, STARTING_SEEDS),
                prefs.getInt(KEY_HARVESTS, 0),
                prefs.getLong(KEY_PLANTED_AT, 0L),
                prefs.getLong(KEY_GROWTH_BONUS, 0L),
                prefs.getLong(KEY_LAST_WATERED, 0L));
    }

    static boolean plant(Context context, long now) {
        State state = load(context);
        if (state.isPlanted() || state.seeds <= 0) return false;
        prefs(context).edit()
                .putInt(KEY_SEEDS, state.seeds - 1)
                .putLong(KEY_PLANTED_AT, now)
                .putLong(KEY_GROWTH_BONUS, 0L)
                .putLong(KEY_LAST_WATERED, 0L)
                .apply();
        return true;
    }

    static boolean water(Context context, long now) {
        State state = load(context);
        if (!state.canWater(now)) return false;
        prefs(context).edit()
                .putLong(KEY_GROWTH_BONUS, state.growthBonus + WATER_GROWTH_BONUS_MS)
                .putLong(KEY_LAST_WATERED, now)
                .apply();
        return true;
    }

    static boolean harvest(Context context, long now) {
        State state = load(context);
        if (!state.isPlanted() || state.growthAt(now) < MATURE_AT_MS) return false;
        prefs(context).edit()
                .putInt(KEY_SEEDS, state.seeds + 2)
                .putInt(KEY_HARVESTS, state.harvests + 1)
                .putLong(KEY_PLANTED_AT, 0L)
                .putLong(KEY_GROWTH_BONUS, 0L)
                .putLong(KEY_LAST_WATERED, 0L)
                .apply();
        return true;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
