package wallet.send;

import org.bitcoinj.base.Address;
import org.bitcoinj.base.Coin;
import wallet.main.R;
import wallet.ui.LocalizedErrors;

/** Validated output requested by the sender or a Payment Protocol request. */
public final class SendOutput {
    public final Address address;
    public final Coin amount;

    public SendOutput(Address address, Coin amount) {
        if (address == null || amount == null || !amount.isPositive()) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.error_amount_empty);
        }
        this.address = address;
        this.amount = amount;
    }
}
