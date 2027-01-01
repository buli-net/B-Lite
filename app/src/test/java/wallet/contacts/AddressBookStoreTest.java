package wallet.contacts;

import static org.junit.Assert.*;

import android.content.Context;

import org.bitcoinj.base.BitcoinNetwork;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

import wallet.network.NetworkConfig;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class AddressBookStoreTest {
    private Context context;
    private static final String A = "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa";
    private static final String B = "1BoatSLRHtKNngkdXEeobR76b53LETtpyT";

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("address_book", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("address_book_signet", Context.MODE_PRIVATE).edit().clear().commit();
        context.getSharedPreferences("bitcoin_network", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void addsUniqueContactsAndSortsByName() {
        assertTrue(AddressBookStore.add(context, "Zebra", A));
        assertTrue(AddressBookStore.add(context, "Alice", B));
        assertFalse(AddressBookStore.add(context, "Duplicate", A));
        List<AddressBookStore.Entry> entries = AddressBookStore.load(context);
        assertEquals(2, entries.size());
        assertEquals("Alice", entries.get(0).name);
        assertEquals("Zebra", entries.get(1).name);
        assertEquals("Zebra", AddressBookStore.find(context, A).name);
    }

    @Test public void updatesWithoutAllowingDuplicateAddressAndCanRemove() {
        assertTrue(AddressBookStore.add(context, "Alice", A));
        assertTrue(AddressBookStore.add(context, "Bob", B));
        assertFalse(AddressBookStore.update(context, A, new AddressBookStore.Entry("Alice", B)));
        assertTrue(AddressBookStore.update(context, A,
                new AddressBookStore.Entry("Alice updated", A, "Org", "123", "a@example.com", "", "note")));
        assertEquals("Alice updated", AddressBookStore.find(context, A).name);
        assertTrue(AddressBookStore.remove(context, A));
        assertNull(AddressBookStore.find(context, A));
        assertEquals(1, AddressBookStore.load(context).size());
    }

    @Test public void addressBooksAreNetworkScoped() {
        AddressBookStore.add(context, "Mainnet contact", A);
        NetworkConfig.set(context, BitcoinNetwork.SIGNET);
        AddressBookStore.add(context, "Signet contact", B);
        assertEquals("Signet contact", AddressBookStore.find(context, B).name);
        assertNull(AddressBookStore.find(context, A));
        NetworkConfig.set(context, BitcoinNetwork.MAINNET);
        assertEquals("Mainnet contact", AddressBookStore.find(context, A).name);
    }

    @Test public void avatarFileNamesCannotEscapePrivateAvatarDirectory() {
        assertNotNull(AddressBookStore.getAvatarFile(context, "avatar_0123456789abcdef0123456789abcdef.jpg"));
        assertNull(AddressBookStore.getAvatarFile(context, "../../wallet.wallet"));
        assertNull(AddressBookStore.getAvatarFile(context, "avatar_bad.jpg"));
    }
}
