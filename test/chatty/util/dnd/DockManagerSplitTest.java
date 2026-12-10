package chatty.util.dnd;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Splitting a tab into its own pane and merging all panes back must behave
 * like the equivalent drag and drop, and refuse when there is nothing to do.
 */
public class DockManagerSplitTest {

    private static DockManager createManager() {
        return new DockManager(new DockListener() {
            @Override
            public void activeContentChanged(DockPopout popout, DockContent content, boolean focusChange) {
            }

            @Override
            public void popoutOpened(DockPopout popout, DockContent content) {
            }

            @Override
            public void popoutClosed(DockPopout popout, List<DockContent> content) {
            }

            @Override
            public void contentAdded(DockContent content) {
            }

            @Override
            public void contentRemoved(DockContent content) {
            }

            @Override
            public void popoutClosing(DockPopout popout) {
            }
        });
    }

    private static DockContent addContent(DockManager m, String title) {
        DockContent content = new DockContentContainer<>(title, new JLabel(title), m);
        m.addContent(content);
        return content;
    }

    @Test
    public void test_split_singleTab_returnsFalse() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DockManager m = createManager();
            DockContent a = addContent(m, "a");

            assertFalse(m.split(a, DockDropInfo.DropType.RIGHT));
            assertEquals(Collections.emptyList(), m.getContentsInOtherPanes(a));
        });
    }

    @Test
    public void test_split_twoTabs_movesIntoNewPane() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DockManager m = createManager();
            DockContent a = addContent(m, "a");
            DockContent b = addContent(m, "b");

            assertTrue(m.split(b, DockDropInfo.DropType.RIGHT));
            assertEquals(Arrays.asList(b), m.getContentsInOtherPanes(a));
        });
    }

    @Test
    public void test_split_centerLocation_returnsFalse() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DockManager m = createManager();
            addContent(m, "a");
            DockContent b = addContent(m, "b");

            assertFalse(m.split(b, DockDropInfo.DropType.CENTER));
        });
    }

    @Test
    public void test_mergeAll_afterSplit_singlePaneAgain() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DockManager m = createManager();
            DockContent a = addContent(m, "a");
            DockContent b = addContent(m, "b");
            m.split(b, DockDropInfo.DropType.RIGHT);

            assertTrue(m.mergeAll(a));
            assertEquals(Collections.emptyList(), m.getContentsInOtherPanes(a));
            assertTrue(m.getContents().containsAll(Arrays.asList(a, b)));
            assertEquals(2, m.getContents().size());
        });
    }

    @Test
    public void test_mergeAll_onePane_returnsFalse() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            DockManager m = createManager();
            DockContent a = addContent(m, "a");
            addContent(m, "b");

            assertFalse(m.mergeAll(a));
        });
    }

}
