package wallet.crypto;

import org.bitcoinj.base.BitcoinNetwork;
import org.bitcoinj.crypto.ECKey;
import org.bitcoinj.crypto.MnemonicCode;
import org.bitcoinj.params.MainNetParams;
import org.bouncycastle.util.encoders.Hex;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import wallet.network.NetworkConfig;
import wallet.ui.LocalizedErrors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

/** Regression tests for recovery phrase validation and private-key export/import encoding. */
public class WalletCryptoRegressionTest {

    private static List<String> validTwelveWordPhrase() {
        List<String> words = new ArrayList<>(Collections.nCopies(11, "abandon"));
        words.add("about");
        return words;
    }

    @Test
    public void acceptsKnownValidBip39TwelveWordPhrase() throws Exception {
        new MnemonicCode().check(validTwelveWordPhrase());
    }

    @Test
    public void rejectsBip39PhraseWithInvalidChecksum() throws Exception {
        List<String> words = new ArrayList<>(Collections.nCopies(12, "abandon"));
        try {
            new MnemonicCode().check(words);
            fail("A phrase with an invalid BIP39 checksum must be rejected.");
        } catch (Exception expected) {
            // Expected: the checksum does not match the supplied words.
        }
    }

    @Test
    public void mainnetWifDecodesToTheOriginalPrivateKeyHex() {
        byte[] privateKeyBytes = new byte[32];
        privateKeyBytes[privateKeyBytes.length - 1] = 1;
        ECKey originalKey = ECKey.fromPrivate(privateKeyBytes, true);
        String wif = originalKey.getPrivateKeyEncoded(MainNetParams.get()).toString();

        assertEquals(
                Hex.toHexString(originalKey.getPrivKeyBytes()),
                WifCodec.privateKeyHex(wif, MainNetParams.get()));
    }

    @Test
    public void rejectsMainnetWifWhenSignetIsSelected() {
        byte[] privateKeyBytes = new byte[32];
        privateKeyBytes[privateKeyBytes.length - 1] = 1;
        ECKey key = ECKey.fromPrivate(privateKeyBytes, true);
        String mainnetWif = key.getPrivateKeyEncoded(MainNetParams.get()).toString();

        try {
            WifCodec.privateKeyHex(
                    mainnetWif,
                    NetworkConfig.parameters(BitcoinNetwork.SIGNET));
            fail("A Mainnet WIF must not be accepted with Signet parameters.");
        } catch (LocalizedErrors.IllegalArgumentException expected) {
            // Expected: the WIF version byte does not match Signet.
        }
    }

    @Test
    public void rejectsMalformedWif() {
        try {
            WifCodec.privateKeyHex("not-a-wif", MainNetParams.get());
            fail("Malformed WIF data must be rejected.");
        } catch (LocalizedErrors.IllegalArgumentException expected) {
            // Expected: bitcoinj rejected the Base58/WIF data.
        }
    }
}
