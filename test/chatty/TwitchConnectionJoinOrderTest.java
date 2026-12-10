package chatty;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;

/**
 * JOINs are sent one at a time with a delay, so with many channels open the
 * ones shown in the GUI should not wait behind hidden ones on reconnect.
 */
public class TwitchConnectionJoinOrderTest {

    @Test
    public void test_orderForJoin_priorityFirstThenAlphabetical() {
        Set<String> open = Set.of("#c", "#a", "#d", "#b");
        assertEquals(List.of("#d", "#b", "#a", "#c"),
                new ArrayList<>(TwitchConnection.orderForJoin(open, List.of("#d", "#b"))));
    }

    @Test
    public void test_orderForJoin_priorityChannelNotOpen_skipped() {
        assertEquals(List.of("#a"),
                new ArrayList<>(TwitchConnection.orderForJoin(Set.of("#a"), List.of("#closed"))));
    }

    @Test
    public void test_orderForJoin_nullPriority_alphabetical() {
        assertEquals(List.of("#a", "#b"),
                new ArrayList<>(TwitchConnection.orderForJoin(Set.of("#b", "#a"), null)));
    }

}
