package wallet.classicgames;

import android.content.Context;
import android.content.SharedPreferences;

/** Stores independent best scores for the classic game collection. */
public final class ClassicGameDataStore {
    private static final String PREFERENCES = "classic_games_preferences";
    private static final String PREFIX = "best_";

    private ClassicGameDataStore() { }

    public static int getBestScore(Context context, String gameId) {
        return preferences(context).getInt(PREFIX + gameId, 0);
    }

    public static int recordScore(Context context, String gameId, int score) {
        SharedPreferences prefs = preferences(context);
        int best = prefs.getInt(PREFIX + gameId, 0);
        if (score > best) {
            prefs.edit().putInt(PREFIX + gameId, score).apply();
            return score;
        }
        return best;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }
}
