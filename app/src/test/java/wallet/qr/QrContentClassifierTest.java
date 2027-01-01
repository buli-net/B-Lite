package wallet.qr;

import static org.junit.Assert.*;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class QrContentClassifierTest {
    @Test public void classifiesBitcoinUrlWifiAndPlainText() {
        assertEquals(QrPayloadBuilder.TYPE_BITCOIN,
                QrContentClassifier.detect("bitcoin:1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa").type);
        assertEquals(QrPayloadBuilder.TYPE_URL, QrContentClassifier.detect("https://example.com").type);
        assertEquals(QrPayloadBuilder.TYPE_WIFI, QrContentClassifier.detect("WIFI:T:WPA;S:Office;P:secret;;").type);
        assertEquals(QrPayloadBuilder.TYPE_TEXT, QrContentClassifier.detect("just some text").type);
    }

    @Test public void trimsInputAndRecognizesEmailAndTelephone() {
        assertEquals(QrPayloadBuilder.TYPE_EMAIL, QrContentClassifier.detect(" user@example.com ").type);
        assertEquals(QrPayloadBuilder.TYPE_PHONE, QrContentClassifier.detect("tel:+84123456789").type);
    }
}
