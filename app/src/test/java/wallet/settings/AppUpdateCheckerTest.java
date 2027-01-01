package wallet.settings;

import static org.junit.Assert.*;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AppUpdateCheckerTest {
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("app_update_preferences", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void normalizesOnlyHttpsOrigins() {
        assertEquals("example.com", AppUpdateChecker.normalizeUpdateHost(" EXAMPLE.COM "));
        assertEquals("example.com", AppUpdateChecker.normalizeUpdateHost("https://Example.com/"));
        assertEquals("example.com:8443", AppUpdateChecker.normalizeUpdateHost("https://example.com:8443"));
        assertNull(AppUpdateChecker.normalizeUpdateHost("http://example.com"));
        assertNull(AppUpdateChecker.normalizeUpdateHost("https://example.com/path"));
        assertNull(AppUpdateChecker.normalizeUpdateHost("https://user@example.com"));
        assertNull(AppUpdateChecker.normalizeUpdateHost("https://example.com?token=x"));
    }

    @Test public void savesAndClearsUpdateHost() {
        assertTrue(AppUpdateChecker.setUpdateHost(context, "BULI-NET.GITHUB.IO"));
        assertEquals("buli-net.github.io", AppUpdateChecker.getUpdateHost(context));
        assertTrue(AppUpdateChecker.hasConfiguredUpdateHost(context));
        assertTrue(AppUpdateChecker.setUpdateHost(context, ""));
        assertEquals("", AppUpdateChecker.getUpdateHost(context));
        assertFalse(AppUpdateChecker.hasConfiguredUpdateHost(context));
        assertFalse(AppUpdateChecker.setUpdateHost(context, "http://insecure.example"));
    }

    @Test public void automaticCheckIntervalsAreWhitelisted() {
        int[] intervals = AppUpdateChecker.getSupportedAutomaticCheckIntervalsMinutes();
        assertEquals(Arrays.asList(15, 30, 60, 180, 360, 720, 1440),
                Arrays.asList(intervals[0], intervals[1], intervals[2], intervals[3], intervals[4], intervals[5], intervals[6]));
        assertEquals(360, AppUpdateChecker.getAutomaticCheckIntervalMinutes(context));
        AppUpdateChecker.setAutomaticCheckIntervalMinutes(context, 60);
        assertEquals(60, AppUpdateChecker.getAutomaticCheckIntervalMinutes(context));
        AppUpdateChecker.setAutomaticCheckIntervalMinutes(context, 61);
        assertEquals(60, AppUpdateChecker.getAutomaticCheckIntervalMinutes(context));
    }
}
