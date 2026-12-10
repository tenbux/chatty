package chatty.gui.components;

import chatty.gui.components.AutoModDialog.Item;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * The all-channels view lists held messages from every channel in the order
 * they arrived, and trimming one channel must not remove another channel's
 * row.
 */
public class AutoModDialogMergeTest {

    @Test
    public void test_mergeByArrival_interleavedRooms_arrivalOrder() {
        Item a1 = new Item(null, null);
        Item b1 = new Item(null, null);
        Item a2 = new Item(null, null);
        assertEquals(List.of(a1, b1, a2),
                AutoModDialog.mergeByArrival(List.of(List.of(a1, a2), List.of(b1))));
    }

    @Test
    public void test_addAndEvictOldest_overLimit_returnsThatRoomsOldest() {
        List<Item> room = new ArrayList<>();
        Item first = new Item(null, null);
        room.add(first);
        room.add(new Item(null, null));
        assertSame(first, AutoModDialog.addAndEvictOldest(room, new Item(null, null), 2));
        assertEquals(2, room.size());
    }

    @Test
    public void test_addAndEvictOldest_underLimit_returnsNull() {
        assertNull(AutoModDialog.addAndEvictOldest(new ArrayList<>(), new Item(null, null), 2));
    }

}
