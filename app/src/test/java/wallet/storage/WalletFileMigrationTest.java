package wallet.storage;

import static org.junit.Assert.*;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class WalletFileMigrationTest {
    @Test public void migratesLegacyWalletAndChainFilesWithoutDeletingSources() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        String name = "migration-test-" + System.nanoTime();
        File oldWallet = new File(context.getCacheDir(), name + ".wallet");
        File oldChain = new File(context.getCacheDir(), name + ".spvchain");
        byte[] wallet = "wallet-data".getBytes(StandardCharsets.UTF_8);
        byte[] chain = "chain-data".getBytes(StandardCharsets.UTF_8);
        Files.write(oldWallet.toPath(), wallet);
        Files.write(oldChain.toPath(), chain);

        WalletFileMigration.migrate(context, name);

        File newWallet = new File(context.getFilesDir(), name + ".wallet");
        File newChain = new File(context.getFilesDir(), name + ".spvchain");
        assertArrayEquals(wallet, Files.readAllBytes(newWallet.toPath()));
        assertArrayEquals(chain, Files.readAllBytes(newChain.toPath()));
        assertTrue(oldWallet.exists());
        assertTrue(oldChain.exists());
    }

    @Test public void doesNotOverwriteExistingPersistentWallet() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        String name = "migration-existing-" + System.nanoTime();
        File oldWallet = new File(context.getCacheDir(), name + ".wallet");
        File newWallet = new File(context.getFilesDir(), name + ".wallet");
        Files.write(oldWallet.toPath(), "old".getBytes(StandardCharsets.UTF_8));
        Files.write(newWallet.toPath(), "current".getBytes(StandardCharsets.UTF_8));

        WalletFileMigration.migrate(context, name);

        assertEquals("current", new String(Files.readAllBytes(newWallet.toPath()), StandardCharsets.UTF_8));
    }
}
