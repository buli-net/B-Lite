package wallet.send;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.junit.After;
import org.junit.Test;

public class CoinControlTest {
    @After public void tearDown() { CoinControl.clear(); }

    @Test public void storesOnlyCurrentSelectionAndReturnsDefensiveSnapshot() {
        Set<String> initial = new HashSet<>(Arrays.asList("tx-a:0", "tx-b:1"));
        CoinControl.setSelected(initial);
        initial.clear();

        assertTrue(CoinControl.isSelected("tx-a:0"));
        assertTrue(CoinControl.isSelected("tx-b:1"));
        assertFalse(CoinControl.isSelected("tx-c:0"));

        Set<String> snapshot = CoinControl.getSelected();
        assertThrows(UnsupportedOperationException.class, () -> snapshot.add("tx-c:0"));
        CoinControl.setSelected(new HashSet<>(Arrays.asList("tx-c:2")));
        assertFalse(CoinControl.isSelected("tx-a:0"));
        assertTrue(CoinControl.isSelected("tx-c:2"));
    }

    @Test public void clearRemovesAllSelectedOutpoints() {
        CoinControl.setSelected(new HashSet<>(Arrays.asList("tx-a:0")));
        CoinControl.clear();
        assertTrue(CoinControl.getSelected().isEmpty());
        assertFalse(CoinControl.isSelected("tx-a:0"));
    }
}
