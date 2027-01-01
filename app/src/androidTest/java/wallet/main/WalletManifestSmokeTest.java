package wallet.main;

import android.content.Context;
import android.content.Intent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/** Smoke test that checks the installed app exposes the expected launcher Activity. */
@RunWith(AndroidJUnit4.class)
public class WalletManifestSmokeTest {

    @Test
    public void launcherActivityIsRegisteredInInstalledPackage() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent launchIntent = context.getPackageManager()
                .getLaunchIntentForPackage(context.getPackageName());

        assertNotNull("The wallet package must expose a launcher intent.", launchIntent);
        assertNotNull("The launcher intent must resolve to an Activity.", launchIntent.getComponent());
        assertEquals(MainActivity.class.getName(), launchIntent.getComponent().getClassName());
    }
}
