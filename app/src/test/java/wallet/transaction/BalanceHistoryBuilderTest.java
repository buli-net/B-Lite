package wallet.transaction;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.Collections;

import org.bitcoinj.base.Coin;
import org.junit.Test;

import wallet.model.TransactionItem;

public class BalanceHistoryBuilderTest {
    private static TransactionItem item(long satoshis, long timestamp, boolean dead) {
        return new TransactionItem("", "", Coin.ofSat(satoshis), "", "", "", "", "", "",
                timestamp, dead);
    }

    @Test public void reconstructsChronologicalBalanceAndIgnoresDeadTransactions() {
        long now = System.currentTimeMillis();
        long genesis = now - 60_000L;
        long receiveTime = now - 30_000L;
        long spendTime = now - 10_000L;

        BalanceHistoryBuilder.Result result = BalanceHistoryBuilder.build(Arrays.asList(
                item(-2_000, spendTime, false),
                item(5_000, receiveTime, false),
                item(99_000, now - 5_000L, true)), Coin.ofSat(3_000), genesis);

        assertTrue(result.available);
        assertEquals(genesis, result.historyStartTimeMillis);
        assertEquals(3, result.points.size());
        assertEquals(0L, result.points.get(0).balanceSatoshis);
        assertEquals(5_000L, result.points.get(1).balanceSatoshis);
        assertEquals(3_000L, result.points.get(2).balanceSatoshis);
    }

    @Test public void refusesHistoryWhenEventsDoNotReconcileWithCurrentBalance() {
        long now = System.currentTimeMillis();
        BalanceHistoryBuilder.Result result = BalanceHistoryBuilder.build(
                Collections.singletonList(item(100, now - 1_000L, false)),
                Coin.ofSat(99), now - 10_000L);
        assertFalse(result.available);
        assertTrue(result.points.isEmpty());
    }

    @Test public void refusesNegativeRunningBalanceAndInvalidEventTime() {
        long now = System.currentTimeMillis();
        assertFalse(BalanceHistoryBuilder.build(
                Collections.singletonList(item(-1, now - 1_000L, false)),
                Coin.ZERO, now - 10_000L).available);
        assertFalse(BalanceHistoryBuilder.build(
                Collections.singletonList(item(1, now + 60_000L, false)),
                Coin.ofSat(1), now - 10_000L).available);
    }

    @Test public void nullOrNegativeInputsAreUnavailable() {
        assertFalse(BalanceHistoryBuilder.build(null, Coin.ZERO, 1L).available);
        assertFalse(BalanceHistoryBuilder.build(Collections.emptyList(), null, 1L).available);
        assertFalse(BalanceHistoryBuilder.build(Collections.emptyList(), Coin.ofSat(-1), 1L).available);
    }
}
