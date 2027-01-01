package wallet.storage;

import static org.junit.Assert.*;

import android.content.Context;

import org.bitcoinj.base.BitcoinNetwork;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;

import wallet.network.NetworkConfig;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ImportedWalletStoreTest {
    private Context context;
    private static final String A = "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa";
    private static final String B = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT";

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("bitcoin_network", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("imported_wif_wallets", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("imported_wif_wallets_signet", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void registryPreservesInsertionOrderAndDoesNotDuplicateAddresses() {
        ImportedWalletStore.register(context, " " + A + " ");
        ImportedWalletStore.register(context, B);
        ImportedWalletStore.register(context, A);
        assertEquals(Arrays.asList(A, B), ImportedWalletStore.getAddresses(context));
    }

    @Test public void metadataIsStoredAndRemovedTogether() {
        ImportedWalletStore.setName(context, A, " Cold wallet ");
        ImportedWalletStore.setAddressType(context, A, "P2WPKH");
        ImportedWalletStore.setBip38Key(context, A, " 6Pxxxxxxxx ");

        assertEquals("Cold wallet", ImportedWalletStore.getName(context, A, 1));
        assertEquals("P2WPKH", ImportedWalletStore.getAddressType(context, A));
        assertEquals("6Pxxxxxxxx", ImportedWalletStore.getBip38Key(context, A));

        ImportedWalletStore.remove(context, A);
        assertTrue(ImportedWalletStore.getAddresses(context).isEmpty());
        assertNull(ImportedWalletStore.getBip38Key(context, A));
    }

    @Test public void mainnetAndSignetRegistriesAreIsolated() {
        ImportedWalletStore.register(context, A);
        NetworkConfig.set(context, BitcoinNetwork.SIGNET);
        ImportedWalletStore.register(context, B);
        assertEquals(Arrays.asList(B), ImportedWalletStore.getAddresses(context));
        NetworkConfig.set(context, BitcoinNetwork.MAINNET);
        assertEquals(Arrays.asList(A), ImportedWalletStore.getAddresses(context));
    }
}
