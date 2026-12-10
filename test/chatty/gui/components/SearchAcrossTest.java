package chatty.gui.components;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import static chatty.gui.components.SearchDialog.searchAcross;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * Searching all channels moves on to the next channel once the current one
 * has no more matches, wrapping around to where it started.
 */
public class SearchAcrossTest {

    @Test
    public void test_searchAcross_hitInStart_returnsStart() {
        assertEquals("a", searchAcross(List.of("a", "b"), "a", s -> s.equals("a")));
    }

    @Test
    public void test_searchAcross_hitLater_wraps() {
        List<String> searched = new ArrayList<>();
        assertEquals("a", searchAcross(List.of("a", "b", "c"), "b", s -> {
            searched.add(s);
            return s.equals("a");
        }));
        assertEquals(List.of("b", "c", "a"), searched);
    }

    @Test
    public void test_searchAcross_noHit_null() {
        assertNull(searchAcross(List.of("a", "b"), "a", s -> false));
    }

    @Test
    public void test_searchAcross_singleChannelExhausted_retriesFromNewest() {
        // The first call runs out of older matches, the retry starts over
        Predicate<String> once = new Predicate<>() {
            int calls;
            @Override
            public boolean test(String s) {
                return calls++ > 0;
            }
        };
        assertEquals("a", searchAcross(List.of("a"), "a", once));
    }

    @Test
    public void test_searchAcross_startNotInList_searchesAll() {
        assertEquals("b", searchAcross(List.of("a", "b"), "x", s -> s.equals("b")));
    }

}
