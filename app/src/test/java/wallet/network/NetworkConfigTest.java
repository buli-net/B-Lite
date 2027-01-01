package wallet.network;

import static org.junit.Assert.*;

import android.content.Context;

import org.bitcoinj.base.BitcoinNetwork;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import com.google.common.net.HostAndPort;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class NetworkConfigTest {
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.getSharedPreferences("bitcoin_network", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void defaultsToMainnetAndLiteModeForBothNetworks() {
        assertEquals(BitcoinNetwork.MAINNET, NetworkConfig.get(context));
        assertEquals(NetworkConfig.SyncMode.LITE,
                NetworkConfig.getSyncMode(context, BitcoinNetwork.MAINNET));
        assertEquals(NetworkConfig.SyncMode.LITE,
                NetworkConfig.getSyncMode(context, BitcoinNetwork.SIGNET));
    }

    @Test public void networkAndSyncModesAreStoredIndependently() {
        NetworkConfig.set(context, BitcoinNetwork.SIGNET);
        NetworkConfig.setSyncMode(context, BitcoinNetwork.MAINNET, NetworkConfig.SyncMode.FULL);
        NetworkConfig.setSyncMode(context, BitcoinNetwork.SIGNET, NetworkConfig.SyncMode.LITE);

        assertEquals(BitcoinNetwork.SIGNET, NetworkConfig.get(context));
        assertEquals(NetworkConfig.SyncMode.FULL,
                NetworkConfig.getSyncMode(context, BitcoinNetwork.MAINNET));
        assertEquals(NetworkConfig.SyncMode.LITE,
                NetworkConfig.getSyncMode(context, BitcoinNetwork.SIGNET));
    }

    @Test public void peerSettingsAreNetworkScopedAndInvalidValuesFallBack() {
        NetworkConfig.setPeerSettings(context, BitcoinNetwork.MAINNET,
                "node.example:8333", true, 8);
        NetworkConfig.setPeerSettings(context, BitcoinNetwork.SIGNET,
                "signet.example:38333", true, 1001);

        assertEquals("node.example:8333",
                NetworkConfig.getTrustedPeerInput(context, BitcoinNetwork.MAINNET));
        assertTrue(NetworkConfig.isTrustedPeersOnly(context, BitcoinNetwork.MAINNET));
        assertEquals(8, NetworkConfig.getMaxPeerConnections(context, BitcoinNetwork.MAINNET));
        assertEquals("signet.example:38333",
                NetworkConfig.getTrustedPeerInput(context, BitcoinNetwork.SIGNET));
        assertTrue(NetworkConfig.isTrustedPeersOnly(context, BitcoinNetwork.SIGNET));
        assertEquals(NetworkConfig.DEFAULT_MAX_PEER_CONNECTIONS,
                NetworkConfig.getMaxPeerConnections(context, BitcoinNetwork.SIGNET));
    }

    @Test public void trustedPeerParserUsesNetworkDefaultPortsAndDeduplicates() {
        List<HostAndPort> mainnet = NetworkConfig.parseTrustedPeerInput(
                "node.example, NODE.example:8333 other.example:9000", BitcoinNetwork.MAINNET);
        assertEquals(2, mainnet.size());
        assertEquals(8333, mainnet.get(0).getPortOrDefault(-1));
        assertEquals(9000, mainnet.get(1).getPortOrDefault(-1));

        List<HostAndPort> signet = NetworkConfig.parseTrustedPeerInput(
                "signet.example", BitcoinNetwork.SIGNET);
        assertEquals(1, signet.size());
        assertEquals(NetworkConfig.parameters(BitcoinNetwork.SIGNET).getPort(),
                signet.get(0).getPortOrDefault(-1));
    }

    @Test public void trustedPeerParserRejectsBadPortsAndTooManyPeers() {
        assertThrows(IllegalArgumentException.class,
                () -> NetworkConfig.parseTrustedPeerInput("node.example:0", BitcoinNetwork.MAINNET));
        assertThrows(IllegalArgumentException.class,
                () -> NetworkConfig.parseTrustedPeerInput("node.example:65536", BitcoinNetwork.MAINNET));
        StringBuilder tooMany = new StringBuilder();
        for (int i = 0; i < 17; i++) {
            if (i > 0) tooMany.append(' ');
            tooMany.append("node").append(i).append(".example");
        }
        assertThrows(IllegalArgumentException.class,
                () -> NetworkConfig.parseTrustedPeerInput(tooMany.toString(), BitcoinNetwork.MAINNET));
    }

    @Test public void peerLimitValidationIncludesCustomRange() {
        assertFalse(NetworkConfig.isValidMaxPeerConnections(0));
        assertTrue(NetworkConfig.isValidMaxPeerConnections(1));
        assertTrue(NetworkConfig.isValidMaxPeerConnections(1000));
        assertFalse(NetworkConfig.isValidMaxPeerConnections(1001));
    }
}
