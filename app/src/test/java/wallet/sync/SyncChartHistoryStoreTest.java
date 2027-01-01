package wallet.sync;

import static org.junit.Assert.*;

import android.content.Context;

import org.bitcoinj.base.BitcoinNetwork;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SyncChartHistoryStoreTest {
    @Test public void persistsSamplesInTimestampOrderAndKeepsNonFiniteValuesUnavailable() {
        Context context = RuntimeEnvironment.getApplication();
        context.deleteDatabase("sync_chart_history_mainnet.db");
        SyncChartHistoryStore store = new SyncChartHistoryStore(context, BitcoinNetwork.MAINNET);
        long now = System.currentTimeMillis();
        store.save(sample(now + 2_000L, 102, Float.NaN));
        store.save(sample(now + 1_000L, 101, 4.5f));

        List<SyncChartHistoryStore.Sample> samples = store.loadSince(now);
        assertEquals(2, samples.size());
        assertEquals(now + 1_000L, samples.get(0).timestampMillis);
        assertEquals(101f, samples.get(0).bestChain, 0.001f);
        assertEquals(4.5f, samples.get(0).progressPercent, 0.001f);
        assertTrue(Float.isNaN(samples.get(1).progressPercent));
        store.close();
    }

    @Test public void replacesDuplicateTimestampAndPrunesOlderThanRetentionWindow() {
        Context context = RuntimeEnvironment.getApplication();
        context.deleteDatabase("sync_chart_history_mainnet.db");
        SyncChartHistoryStore store = new SyncChartHistoryStore(context, BitcoinNetwork.MAINNET);
        long now = System.currentTimeMillis();
        store.save(sample(now - SyncChartHistoryStore.RETENTION_MILLIS - 1_000L, 10, 1));
        store.save(sample(now, 20, 2));
        store.save(sample(now, 30, 3));

        List<SyncChartHistoryStore.Sample> samples = store.loadSince(now - SyncChartHistoryStore.RETENTION_MILLIS - 10_000L);
        assertEquals(1, samples.size());
        assertEquals(30f, samples.get(0).bestChain, 0.001f);
        store.close();
    }

    @Test public void mainnetAndSignetUseSeparateDatabases() {
        Context context = RuntimeEnvironment.getApplication();
        context.deleteDatabase("sync_chart_history_mainnet.db");
        context.deleteDatabase("sync_chart_history_signet.db");
        SyncChartHistoryStore mainnet = new SyncChartHistoryStore(context, BitcoinNetwork.MAINNET);
        SyncChartHistoryStore signet = new SyncChartHistoryStore(context, BitcoinNetwork.SIGNET);
        long now = System.currentTimeMillis();
        mainnet.save(sample(now, 100, 1));
        signet.save(sample(now, 200, 2));

        assertEquals(100f, mainnet.loadSince(now).get(0).bestChain, 0.001f);
        assertEquals(200f, signet.loadSince(now).get(0).bestChain, 0.001f);
        mainnet.close();
        signet.close();
    }

    private static SyncChartHistoryStore.Sample sample(long timestamp, float best, float progress) {
        return new SyncChartHistoryStore.Sample(timestamp, best, 500, progress,
                12, 0.5f, 8, 2, 35, 400, 1.2f, 0.4f, 20, 5);
    }
}
