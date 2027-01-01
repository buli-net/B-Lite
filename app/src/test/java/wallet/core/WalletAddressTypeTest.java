package wallet.core;

import static org.junit.Assert.*;

import java.math.BigInteger;

import org.bitcoinj.base.BitcoinNetwork;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.crypto.ECKey;
import org.bitcoinj.params.MainNetParams;
import org.junit.Test;

import wallet.network.NetworkConfig;

public class WalletAddressTypeTest {
    @Test public void normalizesSupportedAndUnknownTypes() {
        assertEquals(WalletAddressType.P2PKH, WalletAddressType.normalize("unknown"));
        assertEquals(WalletAddressType.P2WPKH, WalletAddressType.normalize("P2WPKH"));
        assertEquals(WalletAddressType.P2SH_P2WPKH, WalletAddressType.normalize("P2SH-P2WPKH"));
        assertEquals(WalletAddressType.P2TR, WalletAddressType.normalize("P2TR"));
    }

    @Test public void compressedKeyAndNativeSpendRulesAreConsistent() {
        assertFalse(WalletAddressType.requiresCompressedKey(WalletAddressType.P2PKH));
        assertTrue(WalletAddressType.requiresCompressedKey(WalletAddressType.P2WPKH));
        assertTrue(WalletAddressType.requiresCompressedKey(WalletAddressType.P2TR));
        assertTrue(WalletAddressType.isNativelySpendable(WalletAddressType.P2PKH));
        assertTrue(WalletAddressType.isNativelySpendable(WalletAddressType.P2WPKH));
        assertFalse(WalletAddressType.isNativelySpendable(WalletAddressType.P2SH_P2WPKH));
        assertFalse(WalletAddressType.isNativelySpendable(WalletAddressType.P2TR));
    }

    @Test public void generatesMainnetAddressesForAllSupportedScriptTypes() {
        ECKey key = ECKey.fromPrivate(BigInteger.ONE, true);
        NetworkParameters params = MainNetParams.get();
        String legacy = WalletAddressType.addressForKey(params, key, WalletAddressType.P2PKH).toString();
        String nested = WalletAddressType.addressForKey(params, key, WalletAddressType.P2SH_P2WPKH).toString();
        String native = WalletAddressType.addressForKey(params, key, WalletAddressType.P2WPKH).toString();
        String taproot = WalletAddressType.addressForKey(params, key, WalletAddressType.P2TR).toString();

        assertTrue(legacy.startsWith("1"));
        assertTrue(nested.startsWith("3"));
        assertTrue(native.startsWith("bc1q"));
        assertTrue(taproot.startsWith("bc1p"));
    }

    @Test public void signetAddressUsesSignetHrp() {
        ECKey key = ECKey.fromPrivate(BigInteger.TWO, true);
        assertTrue(WalletAddressType.addressForKey(
                NetworkConfig.parameters(BitcoinNetwork.SIGNET), key, WalletAddressType.P2WPKH)
                .toString().startsWith("tb1q"));
    }
}
