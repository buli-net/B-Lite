package wallet.qr;

import static org.junit.Assert.*;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import wallet.main.R;
import wallet.ui.LocalizedErrors;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class QrPayloadBuilderTest {
    private Map<String, String> values(String... pairs) {
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.put(pairs[i], pairs[i + 1]);
        return values;
    }

    @Test public void buildsHttpsUrlFromBareDomainAndRejectsUnsafeScheme() {
        assertEquals("https://example.com/path",
                QrPayloadBuilder.build(QrPayloadBuilder.TYPE_URL,
                        values("url", "example.com/path")));
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> QrPayloadBuilder.build(QrPayloadBuilder.TYPE_URL,
                        values("url", "ftp://example.com")));
    }

    @Test public void buildsWifiPayloadWithEscapedFieldsAndValidatesPassword() {
        String payload = QrPayloadBuilder.build(QrPayloadBuilder.TYPE_WIFI,
                values("ssid", "Office;WiFi", "password", "pass:word", "security", "WPA", "hidden", "true"));
        assertEquals("WIFI:T:WPA;S:Office\\;WiFi;P:pass\\:word;H:true;;", payload);
        LocalizedErrors.IllegalArgumentException error = assertThrows(
                LocalizedErrors.IllegalArgumentException.class,
                () -> QrPayloadBuilder.build(QrPayloadBuilder.TYPE_WIFI,
                        values("ssid", "Office", "security", "WPA")));
        assertEquals(R.string.qr_error_wifi_password_required, error.resourceId());
    }

    @Test public void buildsBitcoinUriAndRejectsInvalidAmounts() {
        String address = "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa";
        assertEquals("bitcoin:" + address + "?amount=0.001&label=Donation",
                QrPayloadBuilder.build(QrPayloadBuilder.TYPE_BITCOIN,
                        values("btc_address", address, "btc_amount", "0.001", "btc_label", "Donation")));
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> QrPayloadBuilder.build(QrPayloadBuilder.TYPE_BITCOIN,
                        values("btc_address", address, "btc_amount", "21000001")));
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> QrPayloadBuilder.build(QrPayloadBuilder.TYPE_BITCOIN,
                        values("btc_address", address, "btc_amount", "0.000000001")));
    }

    @Test public void validatesLocationCoordinates() {
        assertEquals("geo:10.5,106.7", QrPayloadBuilder.build(QrPayloadBuilder.TYPE_LOCATION,
                values("latitude", "10.5", "longitude", "106.7")));
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> QrPayloadBuilder.build(QrPayloadBuilder.TYPE_LOCATION,
                        values("latitude", "91", "longitude", "106.7")));
    }

    @Test public void rejectsMissingRequiredPayloadFieldsAndUnknownTypes() {
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> QrPayloadBuilder.build(QrPayloadBuilder.TYPE_TEXT, values()));
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> QrPayloadBuilder.build("UNKNOWN", values()));
    }
}
