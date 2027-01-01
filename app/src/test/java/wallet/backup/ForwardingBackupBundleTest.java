package wallet.backup;

import static org.junit.Assert.*;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ForwardingBackupBundleTest {
    private Context context;
    private File directory;

    @Before public void setUp() throws Exception {
        context = RuntimeEnvironment.getApplication();
        directory = new File(context.getCacheDir(), "backup-test-" + System.nanoTime());
        assertTrue(directory.mkdirs());
    }

    private ForwardingBackupBundle.Options noOptionalGroups() {
        ForwardingBackupBundle.Options options = new ForwardingBackupBundle.Options();
        options.forwarding = false;
        options.contacts = false;
        options.importedWalletMetadata = false;
        options.requestMetadata = false;
        options.appSettings = false;
        options.expenseManager = false;
        options.calculator = false;
        options.browser = false;
        options.games = false;
        options.notepad = false;
        options.qrTools = false;
        options.watchOnlyAccounts = false;
        return options;
    }

    @Test public void optionalBackupGroupsAreEnabledByDefaultAndCanAllBeDisabled() {
        ForwardingBackupBundle.Options defaults = new ForwardingBackupBundle.Options();
        assertTrue(defaults.hasOptionalData());
        assertTrue(defaults.forwarding);
        assertTrue(defaults.contacts);
        assertTrue(defaults.watchOnlyAccounts);
        assertFalse(noOptionalGroups().hasOptionalData());
    }

    @Test public void archiveAndRestorePreserveWalletBytesWhenOptionalGroupsAreDisabled() throws Exception {
        byte[] walletBytes = "wallet-test-payload".getBytes(StandardCharsets.UTF_8);
        File wallet = new File(directory, "source.wallet");
        File archive = new File(directory, "backup.zip");
        File restored = new File(directory, "restored.wallet");
        Files.write(wallet.toPath(), walletBytes);

        ForwardingBackupBundle.createArchive(context, wallet, archive, noOptionalGroups());
        ForwardingBackupBundle.RestorePayload payload =
                ForwardingBackupBundle.extractWalletFile(archive, restored);
        try {
            assertArrayEquals(walletBytes, Files.readAllBytes(restored.toPath()));
            assertNull(payload.appDataSnapshot);
        } finally {
            payload.cleanup();
        }
    }

    @Test public void restoreAcceptsLegacyRawWalletFile() throws Exception {
        byte[] bytes = "legacy-wallet".getBytes(StandardCharsets.UTF_8);
        File raw = new File(directory, "legacy.wallet");
        File restored = new File(directory, "restored.wallet");
        Files.write(raw.toPath(), bytes);

        ForwardingBackupBundle.RestorePayload payload =
                ForwardingBackupBundle.extractWalletFile(raw, restored);
        try {
            assertArrayEquals(bytes, Files.readAllBytes(restored.toPath()));
            assertNull(payload.appDataSnapshot);
        } finally {
            payload.cleanup();
        }
    }

    @Test public void rejectsZipWithoutWalletEntry() throws Exception {
        File archive = new File(directory, "missing-wallet.zip");
        File restored = new File(directory, "restored.wallet");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive.toPath()))) {
            zip.putNextEntry(new ZipEntry("../unexpected.txt"));
            zip.write(1);
            zip.closeEntry();
        }
        assertThrows(java.io.IOException.class,
                () -> ForwardingBackupBundle.extractWalletFile(archive, restored));
        assertFalse(restored.exists());
    }
}
