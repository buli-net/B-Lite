package wallet.crypto;

import org.bitcoinj.base.exceptions.AddressFormatException;
import org.bouncycastle.util.encoders.Hex;
import org.bitcoinj.crypto.DumpedPrivateKey;
import org.bitcoinj.core.NetworkParameters;

import wallet.main.R;
import wallet.ui.LocalizedErrors;

/** Thin WIF adapter around bitcoinj; hex formatting is retained for app presentation/export. */
public final class WifCodec {
    private WifCodec() { }

    public static String privateKeyHex(String wif, NetworkParameters parameters) {
        if (parameters == null) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.error_wif_network_mismatch);
        }
        try {
            // Parse against the requested network. Passing null makes bitcoinj consult
            // the global Networks registry, which is not guaranteed to contain Signet.
            // Signet and test-family networks intentionally share the WIF prefix.
            DumpedPrivateKey decoded = DumpedPrivateKey.fromBase58(parameters.network(), wif);
            return toHex(decoded.getKey().getPrivKeyBytes());
        } catch (LocalizedErrors.IllegalArgumentException error) {
            throw error;
        } catch (AddressFormatException.WrongNetwork error) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.error_wif_network_mismatch);
        } catch (AddressFormatException error) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.error_wif_invalid);
        }
    }

    /** Hex formatting for UI/export bytes; key parsing itself is delegated to bitcoinj. */
    public static String toHex(byte[] value) {
        return Hex.toHexString(value);
    }
}
