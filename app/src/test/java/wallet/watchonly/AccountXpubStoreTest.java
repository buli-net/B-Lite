package wallet.watchonly;

import static org.junit.Assert.*;

import android.content.Context;

import org.bitcoinj.base.BitcoinNetwork;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AccountXpubStoreTest {
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("account_xpub_watch", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void exposesThreeSupportedAccountFormats() {
        AccountXpubStore.Format[] formats = AccountXpubStore.formats();
        assertEquals(3, formats.length);
        assertEquals(44, formats[0].purpose);
        assertEquals(49, formats[1].purpose);
        assertEquals(84, formats[2].purpose);
        assertEquals(formats[2].walletType, AccountXpubStore.formatAt(-1).walletType);
        assertEquals(formats[2].walletType, AccountXpubStore.formatAt(99).walletType);
    }

    @Test public void validatesAddressCountBounds() {
        assertFalse(AccountXpubStore.isValidAddressCount(AccountXpubStore.MIN_ADDRESS_COUNT - 1));
        assertTrue(AccountXpubStore.isValidAddressCount(AccountXpubStore.MIN_ADDRESS_COUNT));
        assertTrue(AccountXpubStore.isValidAddressCount(AccountXpubStore.DEFAULT_ADDRESS_COUNT));
        assertTrue(AccountXpubStore.isValidAddressCount(AccountXpubStore.MAX_ADDRESS_COUNT));
        assertFalse(AccountXpubStore.isValidAddressCount(AccountXpubStore.MAX_ADDRESS_COUNT + 1));
    }

    @Test public void validatesAndRestoresEmptyMainnetAndSignetSnapshotsSeparately() throws Exception {
        JSONObject snapshot = new JSONObject()
                .put("mainnet", new JSONObject().put("network", "mainnet").put("records", new JSONArray()))
                .put("signet", new JSONObject().put("network", "signet").put("records", new JSONArray()));

        AccountXpubStore.validateBackupSnapshots(snapshot);
        AccountXpubStore.restoreBackupSnapshots(context, snapshot);

        assertEquals(0, AccountXpubStore.getAccountCount(context, BitcoinNetwork.MAINNET));
        assertEquals(0, AccountXpubStore.getAccountCount(context, BitcoinNetwork.SIGNET));
        assertEquals(0, AccountXpubStore.getConfiguredAddressCount(context, BitcoinNetwork.MAINNET));
    }

    @Test public void rejectsMissingOrMismatchedNetworkSnapshot() {
        assertThrows(JSONException.class,
                () -> AccountXpubStore.validateBackupSnapshots(new JSONObject()));
        JSONObject wrongNetwork = new JSONObject()
                .put("network", "signet")
                .put("records", new JSONArray());
        assertThrows(JSONException.class,
                () -> AccountXpubStore.validateBackupSnapshot("mainnet", wrongNetwork));
    }

    @Test public void rejectsUnsupportedStorageNetwork() {
        JSONObject snapshot = new JSONObject().put("network", "testnet").put("records", new JSONArray());
        assertThrows(JSONException.class,
                () -> AccountXpubStore.validateBackupSnapshot("testnet", snapshot));
    }
}
