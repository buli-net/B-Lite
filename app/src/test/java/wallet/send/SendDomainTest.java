package wallet.send;

import static org.junit.Assert.*;

import org.bitcoinj.base.Coin;
import org.bitcoinj.base.LegacyAddress;
import org.bitcoinj.params.MainNetParams;
import org.junit.Test;

import wallet.main.R;
import wallet.ui.LocalizedErrors;

public class SendDomainTest {
    private static final String ADDRESS = "1A1zP1eP5QGefi2DMPTfTL5SLmv7DivfNa";

    @Test public void recipientNormalizesNullAndWhitespace() {
        SendRecipient recipient = new SendRecipient("  " + ADDRESS + "  ", " 0.001 ");
        assertEquals(ADDRESS, recipient.address);
        assertEquals("0.001", recipient.amount);
        assertEquals("", new SendRecipient(null, null).address);
        assertEquals("", new SendRecipient(null, null).amount);
    }

    @Test public void sendOutputRequiresAddressAndPositiveAmount() {
        assertNotNull(new SendOutput(LegacyAddress.fromBase58(MainNetParams.get(), ADDRESS), Coin.ofSat(1)));
        LocalizedErrors.IllegalArgumentException zero = assertThrows(
                LocalizedErrors.IllegalArgumentException.class,
                () -> new SendOutput(LegacyAddress.fromBase58(MainNetParams.get(), ADDRESS), Coin.ZERO));
        assertEquals(R.string.error_amount_empty, zero.resourceId());
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> new SendOutput(null, Coin.ofSat(1)));
        assertThrows(LocalizedErrors.IllegalArgumentException.class,
                () -> new SendOutput(LegacyAddress.fromBase58(MainNetParams.get(), ADDRESS), Coin.ofSat(-1)));
    }

    @Test public void previewRetainsExactTransactionReviewValues() {
        SendTransactionPreview preview = new SendTransactionPreview(
                Coin.ofSat(10_000), Coin.ofSat(4_000), Coin.ofSat(500),
                Coin.ofSat(4_500), Coin.ofSat(5_500), 5, ADDRESS, 180);
        assertEquals(Coin.ofSat(10_000), preview.balance());
        assertEquals(Coin.ofSat(4_000), preview.amount());
        assertEquals(Coin.ofSat(500), preview.fee());
        assertEquals(Coin.ofSat(4_500), preview.totalDebit());
        assertEquals(Coin.ofSat(5_500), preview.remainingBalance());
        assertEquals(5, preview.feeRateSatVb());
        assertEquals(ADDRESS, preview.recipient());
        assertEquals(180, preview.sizeBytes());
    }
}
