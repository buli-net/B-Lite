package wallet.send;

import static org.junit.Assert.*;

import java.math.BigInteger;

import org.bitcoinj.crypto.ECKey;
import org.bitcoinj.params.MainNetParams;
import org.junit.Test;

import wallet.core.WalletAddressType;

public class TransactionPolicyTest {
    @Test public void usesConservativeDustFallbackForMissingScriptOrAddress() {
        assertEquals(546L, TransactionPolicy.minimumNonDustValue((org.bitcoinj.script.Script) null));
        assertEquals(546L, TransactionPolicy.minimumNonDustValue((org.bitcoinj.base.Address) null));
    }

    @Test public void calculatesNonZeroDustThresholdAndSerializedSizeForSupportedOutputs() {
        ECKey key = ECKey.fromPrivate(BigInteger.ONE, true);
        org.bitcoinj.base.Address legacy = WalletAddressType.addressForKey(
                MainNetParams.get(), key, WalletAddressType.P2PKH);
        org.bitcoinj.base.Address nativeSegwit = WalletAddressType.addressForKey(
                MainNetParams.get(), key, WalletAddressType.P2WPKH);
        org.bitcoinj.base.Address taproot = WalletAddressType.addressForKey(
                MainNetParams.get(), key, WalletAddressType.P2TR);

        assertTrue(TransactionPolicy.minimumNonDustValue(legacy) >= 546L);
        assertTrue(TransactionPolicy.minimumNonDustValue(nativeSegwit) > 0L);
        assertTrue(TransactionPolicy.minimumNonDustValue(taproot) > 0L);
        assertTrue(TransactionPolicy.serializedOutputSize(legacy) > 0);
        assertTrue(TransactionPolicy.serializedOutputSize(nativeSegwit) > 0);
        assertTrue(TransactionPolicy.serializedOutputSize(taproot) > 0);
    }

    @Test public void rejectsNullDestinationForSerializedSize() {
        assertThrows(IllegalArgumentException.class,
                () -> TransactionPolicy.serializedOutputSize((org.bitcoinj.base.Address) null));
        assertThrows(IllegalArgumentException.class,
                () -> TransactionPolicy.serializedOutputSize((org.bitcoinj.script.Script) null));
    }
}
