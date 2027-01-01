package wallet.crypto;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import wallet.main.R;
import wallet.ui.LocalizedErrors;

public class Base58CheckTest {
    private static final String GENESIS_ADDRESS = "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa";

    @Test public void decodesKnownMainnetAddressHash() {
        assertEquals("62e907b15cbf27d5425399ebf6f0fb50ebb88f18",
                Base58Check.addressHashHex(GENESIS_ADDRESS));
    }

    @Test public void decodeAndHexAreConsistent() {
        assertEquals(WifCodec.toHex(Base58Check.decode(GENESIS_ADDRESS)),
                Base58Check.decodePayloadHex(GENESIS_ADDRESS));
    }

    @Test public void rejectsEmptyInput() {
        LocalizedErrors.IllegalArgumentException error = assertThrows(
                LocalizedErrors.IllegalArgumentException.class, () -> Base58Check.decode(""));
        assertEquals(R.string.error_base58_empty, error.resourceId());
    }

    @Test public void rejectsInvalidCharacterAndChecksum() {
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> Base58Check.decode("0OIl"));
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> Base58Check.decode(GENESIS_ADDRESS.substring(0, GENESIS_ADDRESS.length() - 1) + "b"));
    }
}
