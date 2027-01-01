package wallet.browser;

import static org.junit.Assert.*;

import java.util.Calendar;

import org.junit.Test;

public class BrowserDateGroupTest {
    @Test public void groupsDifferentTimesOnSameLocalDayTogether() {
        Calendar first = Calendar.getInstance();
        first.set(2026, Calendar.DECEMBER, 31, 1, 0, 0);
        first.set(Calendar.MILLISECOND, 0);
        Calendar second = (Calendar) first.clone();
        second.set(Calendar.HOUR_OF_DAY, 22);

        assertEquals(BrowserDateGroup.key(first.getTimeInMillis()),
                BrowserDateGroup.key(second.getTimeInMillis()));
        second.add(Calendar.DAY_OF_YEAR, 1);
        assertNotEquals(BrowserDateGroup.key(first.getTimeInMillis()),
                BrowserDateGroup.key(second.getTimeInMillis()));
    }
}
