package wallet.offline;

import static org.junit.Assert.*;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class BluetoothSupportTest {
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences(BluetoothSupport.PREFS, Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void normalizesAndFormatsBluetoothMacAddresses() {
        assertEquals("AABBCCDDEEFF", BluetoothSupport.normalizeMac("aa:bb:cc:dd:ee:ff"));
        assertEquals("AA:BB:CC:DD:EE:FF", BluetoothSupport.formatMac("aabb-ccdd-eeff"));
        assertNull(BluetoothSupport.normalizeMac("not-a-mac"));
        assertNull(BluetoothSupport.formatMac(null));
    }

    @Test public void extractsConfiguredMacFromBluetoothRequestUri() {
        assertEquals("AABBCCDDEEFF",
                BluetoothSupport.getBluetoothMacFromUrl("bt:aa:bb:cc:dd:ee:ff/request"));
        assertNull(BluetoothSupport.getBluetoothMacFromUrl("https://example.com"));
        assertNull(BluetoothSupport.getBluetoothMacFromUrl("bt:invalid"));
    }

    @Test public void persistsMerchantPaymentAcceptanceAndName() {
        assertFalse(BluetoothSupport.isAcceptingPayments(context));
        BluetoothSupport.setAcceptingPayments(context, true);
        context.getSharedPreferences(BluetoothSupport.PREFS, Context.MODE_PRIVATE).edit()
                .putString(BluetoothSupport.KEY_OWN_NAME, " Merchant ")
                .putString(BluetoothSupport.KEY_BLUETOOTH_ADDRESS, "aabbccddeeff").commit();

        assertTrue(BluetoothSupport.isAcceptingPayments(context));
        assertEquals("Merchant", BluetoothSupport.getOwnName(context));
        assertEquals("AABBCCDDEEFF", BluetoothSupport.getConfiguredAddress(context));
    }
}
