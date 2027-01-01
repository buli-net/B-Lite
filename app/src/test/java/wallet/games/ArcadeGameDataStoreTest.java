package wallet.games;

import static org.junit.Assert.*;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import wallet.ui.LocalizedErrors;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ArcadeGameDataStoreTest {
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(ArcadeGameDataStore.PREFERENCES_NAME, Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("arcade_game_scores", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("arcade_game_progress", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void savesBestScoreAndProgressPerGame() {
        ArcadeGameDataStore.setBestScore(context, "snake", 150);
        ArcadeGameDataStore.setBestScore(context, "snake", -5);
        assertEquals(0, ArcadeGameDataStore.getBestScore(context, "snake"));
        ArcadeGameDataStore.setBestScore(context, "snake", 150);
        assertEquals(150, ArcadeGameDataStore.getBestScore(context, "snake"));

        assertTrue(ArcadeGameDataStore.saveProgress(context, "snake", "level=3"));
        assertEquals("level=3", ArcadeGameDataStore.getSavedProgress(context, "snake"));
        assertTrue(ArcadeGameDataStore.clearProgress(context, "snake"));
        assertNull(ArcadeGameDataStore.getSavedProgress(context, "snake"));
    }

    @Test public void migratesLegacyScoreAndProgressOnlyOnce() {
        context.getSharedPreferences("arcade_game_scores", Context.MODE_PRIVATE).edit()
                .putInt("snake", 99).commit();
        context.getSharedPreferences("arcade_game_progress", Context.MODE_PRIVATE).edit()
                .putString("saved_game_tetris", "stage=2").commit();

        assertEquals(99, ArcadeGameDataStore.getBestScore(context, "snake"));
        assertEquals("stage=2", ArcadeGameDataStore.getSavedProgress(context, "tetris"));
        assertTrue(context.getSharedPreferences("arcade_game_scores", Context.MODE_PRIVATE).getAll().isEmpty());
    }

    @Test public void validatesExportKeysAndRejectsPathLikeGameNames() {
        assertTrue(ArcadeGameDataStore.isValidBackupKey("score.snake"));
        assertTrue(ArcadeGameDataStore.isValidBackupKey("progress.tetris"));
        assertFalse(ArcadeGameDataStore.isValidBackupKey("_legacy_migrated_v1"));
        assertFalse(ArcadeGameDataStore.isValidBackupKey("score.../../x"));
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> ArcadeGameDataStore.setBestScore(context, "../bad", 1));
    }
}
