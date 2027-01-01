package wallet.crypto;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.math.BigInteger;

import org.bitcoinj.crypto.ECKey;
import org.bitcoinj.params.MainNetParams;
import org.junit.Test;

import wallet.main.R;
import wallet.network.NetworkConfig;
import wallet.ui.LocalizedErrors;

public class CryptoCodecTest {
    @Test public void mainnetWifDecodesToOriginalPrivateKeyHex() {
        ECKey key = ECKey.fromPrivate(BigInteger.ONE, true);
        String wif = key.getPrivateKeyEncoded(MainNetParams.get()).toString();

        assertEquals(WifCodec.toHex(key.getPrivKeyBytes()),
                WifCodec.privateKeyHex(wif, MainNetParams.get()));
    }

    @Test public void mainnetWifIsRejectedOnSignet() {
        ECKey key = ECKey.fromPrivate(BigInteger.TWO, true);
        String wif = key.getPrivateKeyEncoded(MainNetParams.get()).toString();

        LocalizedErrors.IllegalArgumentException error = assertThrows(
                LocalizedErrors.IllegalArgumentException.class,
                () -> WifCodec.privateKeyHex(wif,
                        NetworkConfig.parameters(org.bitcoinj.base.BitcoinNetwork.SIGNET)));
        assertEquals(R.string.error_wif_network_mismatch, error.resourceId());
    }

    @Test public void malformedWifIsRejectedAsInvalid() {
        LocalizedErrors.IllegalArgumentException error = assertThrows(
                LocalizedErrors.IllegalArgumentException.class,
                () -> WifCodec.privateKeyHex("not-a-wif", MainNetParams.get()));
        assertEquals(R.string.error_wif_invalid, error.resourceId());
    }

    @Test public void nullNetworkIsRejectedAsNetworkMismatch() {
        LocalizedErrors.IllegalArgumentException error = assertThrows(
                LocalizedErrors.IllegalArgumentException.class,
                () -> WifCodec.privateKeyHex("", null));
        assertEquals(R.string.error_wif_network_mismatch, error.resourceId());
    }
}
