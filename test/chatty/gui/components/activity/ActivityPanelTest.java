
package chatty.gui.components.activity;

import chatty.gui.components.activity.ActivityEntry.Kind;
import chatty.gui.components.activity.ActivityEntry.Part;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ActivityPanelTest {

    private static final int CHANNEL_HEIGHT = 600;

    private final AtomicInteger redraws = new AtomicInteger();
    private final ActivityLog log = new ActivityLog() {

        @Override
        public List<ActivityEntry> getEntries(Set<Kind> hidden) {
            redraws.incrementAndGet();
            return super.getEntries(hidden);
        }
    };
    private final List<String> clickedNames = new ArrayList<>();
    private ActivityPanel panel;
    private JWindow window;

    @Before
    public void setUp() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        onEdt(() -> {
            panel = new ActivityPanel(log, new ActivityPanel.Listener() {

                @Override
                public void nameClicked(String username) {
                    clickedNames.add(username);
                }

                @Override
                public void hiddenKindsChanged(Set<Kind> hidden) {
                }

                @Override
                public void heightChanged(int height) {
                }

                @Override
                public void closed() {
                }
            }, () -> CHANNEL_HEIGHT / 2);
            panel.setStyles(new Font(Font.DIALOG, Font.PLAIN, 12), Color.BLACK, Color.WHITE);
            panel.setPanelHeight(200);
        });
    }

    @After
    public void tearDown() throws Exception {
        onEdt(() -> {
            if (window != null) {
                window.dispose();
            }
        });
    }

    @Test
    public void test_entriesChanged_whileHidden_doesNotTouchText() throws Exception {
        showWindow(false);
        onEdt(() -> add(1, "hello"));
        Thread.sleep(300);
        assertEquals("", getText());

        onEdt(() -> panel.setVisible(true));
        assertTrue(getText().endsWith("hello"));
    }

    @Test
    public void test_entriesChanged_100Times_redrawsAtMostTwice() throws Exception {
        showWindow(true);
        onEdt(() -> {
            redraws.set(0);
            for (int i = 0; i < 100; i++) {
                add(i, "entry " + i);
            }
        });
        Thread.sleep(400);
        assertTrue("Redraws: " + redraws, redraws.get() >= 1 && redraws.get() <= 2);
        assertTrue(getText().endsWith("entry 99"));
    }

    @Test
    public void test_controls_areNotFocusable() throws Exception {
        onEdt(() -> assertNotFocusable(panel));
    }

    @Test
    public void test_rebuild_300LongEntries_isFast() throws Exception {
        showWindow(true);
        String mixed = "Hello wörld, привет мир, 你好世界, こんにちは, 안녕하세요, مرحبا, 😀🎉 ";
        String text = mixed.repeat(300 / mixed.length() + 1).substring(0, 300);
        onEdt(() -> {
            for (int i = 0; i < 300; i++) {
                log.add(new ActivityEntry(i, Kind.NOTICE, List.of(new Part("User" + i, "user" + i),
                        new Part(" " + text, null)), null, false, false), false, true);
            }
            long longest = 0;
            for (int i = 0; i < 6; i++) {
                long start = System.nanoTime();
                panel.rebuild();
                long time = (System.nanoTime() - start) / 1_000_000;
                System.out.println("Activity panel rebuild: " + time + " ms");
                longest = Math.max(longest, time);
            }
            assertEquals(300, getText().split("\n").length);
            assertTrue("Took " + longest + " ms", longest <= 250);
        });
    }

    @Test
    public void test_rebuild_updatedAndRemovedEntries_matchesLog() throws Exception {
        showWindow(true);
        onEdt(() -> {
            log.add(keyedEntry(1, "a", "first"), false, true);
            log.add(keyedEntry(2, "b", "second"), false, true);
            log.add(keyedEntry(3, "c", "third"), false, true);
            panel.rebuild();
            assertShowsLog();

            log.add(keyedEntry(2, "b", "second changed"), false, true);
            panel.rebuild();
            assertShowsLog();
            assertTrue(getText().contains("second changed"));

            log.add(keyedEntry(0, "d", "older"), false, true);
            panel.rebuild();
            assertShowsLog();

            log.clear();
            panel.rebuild();
            assertEquals("", getText());

            log.add(keyedEntry(5, "e", "new"), false, true);
            panel.rebuild();
            assertShowsLog();
        });
    }

    @Test
    public void test_showing_manyEntries_addsAllOfThem() throws Exception {
        showWindow(false);
        addMany(300);
        onEdt(() -> panel.setVisible(true));
        Thread.sleep(1500);
        onEdt(this::assertShowsLog);
    }

    private static ActivityEntry keyedEntry(long time, String key, String text) {
        return new ActivityEntry(time, Kind.AUTOMOD, List.of(new Part(text, null)), key, false, true);
    }

    private void assertShowsLog() throws Exception {
        List<String> shown = new ArrayList<>();
        for (String line : getText().split("\n")) {
            shown.add(line.substring(line.indexOf(' ') + 1));
        }
        List<String> expected = new ArrayList<>();
        log.getEntries(EnumSet.noneOf(Kind.class)).forEach(entry -> expected.add(entry.text()));
        assertEquals(expected, shown);
    }

    @Test
    public void test_clickName_reportsLoginName() throws Exception {
        showWindow(true);
        onEdt(() -> {
            log.add(new ActivityEntry(1, Kind.REDEEM, List.of(new Part("SomeUser", "someuser_login"),
                    new Part(" redeemed something", null)), null, false, false), false, true);
            panel.rebuild();
            click(getText().indexOf("redeemed") + 2);
            assertEquals(List.of(), clickedNames);
            click(getText().indexOf("SomeUser") + 2);
            assertEquals(List.of("someuser_login"), clickedNames);
        });
    }

    @Test
    public void test_clickRightOfText_reportsNothing() throws Exception {
        showWindow(true);
        onEdt(() -> {
            log.add(new ActivityEntry(1, Kind.OUTGOING_RAID, List.of(new Part("Raiding ", null),
                    new Part("SomeUser", "someuser")), null, false, false), false, true);
            panel.rebuild();
            Rectangle2D last = position(getText().length() - 1);
            clickAt((int) last.getX() + 100, (int) last.getCenterY());
            assertEquals(List.of(), clickedNames);
        });
    }

    @Test
    public void test_newEntry_whileAtBottom_scrollsToBottom() throws Exception {
        showWindow(true);
        addMany(100);
        assertTrue(isAtBottom());
        onEdt(() -> {
            log.add(entry(1000, "newest"), false, true);
            panel.rebuild();
        });
        assertTrue(isAtBottom());
    }

    @Test
    public void test_newEntry_whileScrolledUp_keepsFirstVisibleEntryInPlace() throws Exception {
        showWindow(true);
        addMany(300);
        onEdt(() -> {
            scrollBar().setValue(scrollBar().getMaximum() / 2);
            String before = firstVisibleLine();
            // The list is full, so this also removes the oldest entries
            for (int i = 0; i < 5; i++) {
                log.add(entry(1000 + i, "new " + i), false, true);
            }
            panel.rebuild();
            assertEquals(before, firstVisibleLine());
        });
    }

    @Test
    public void test_setHiddenKinds_leavesOutEntries() throws Exception {
        showWindow(true);
        onEdt(() -> {
            log.add(new ActivityEntry(1, Kind.CHEER, List.of(new Part("cheered", null)), null, false, false), false, true);
            log.add(entry(2, "kept"), false, true);
            panel.setHiddenKinds(EnumSet.of(Kind.CHEER));
            panel.rebuild();
        });
        assertFalse(getText().contains("cheered"));
        assertTrue(getText().contains("kept"));
    }

    @Test
    public void test_getPreferredSize_height_staysWithinLimits() throws Exception {
        onEdt(() -> {
            panel.setPanelHeight(10);
            assertEquals(60, panel.getPreferredSize().height);
            panel.setPanelHeight(5000);
            assertEquals(CHANNEL_HEIGHT / 2, panel.getPreferredSize().height);
            panel.setPanelHeight(140);
            assertEquals(140, panel.getPreferredSize().height);
        });
    }

    private interface EdtAction {
        void run() throws Exception;
    }

    private static void onEdt(EdtAction action) throws Exception {
        Throwable[] error = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                action.run();
            } catch (Throwable ex) {
                error[0] = ex;
            }
        });
        if (error[0] instanceof Error e) {
            throw e;
        }
        if (error[0] != null) {
            throw (Exception) error[0];
        }
    }

    private void showWindow(boolean isPanelVisible) throws Exception {
        onEdt(() -> {
            window = new JWindow();
            window.setFocusableWindowState(false);
            panel.setVisible(isPanelVisible);
            window.add(panel, BorderLayout.CENTER);
            window.setBounds(0, 0, 400, 200);
            window.setVisible(true);
            window.validate();
        });
    }

    private static ActivityEntry entry(long time, String text) {
        return new ActivityEntry(time, Kind.NOTICE, List.of(new Part(text, null)), null, false, false);
    }

    private void add(long time, String text) {
        log.add(entry(time, text), false, panel.isShowing());
        panel.entriesChanged();
    }

    private void addMany(int count) throws Exception {
        onEdt(() -> {
            for (int i = 0; i < count; i++) {
                log.add(entry(i, "entry " + i), false, true);
            }
            panel.rebuild();
        });
    }

    private JTextPane textPane() {
        return find(panel, JTextPane.class);
    }

    private JScrollBar scrollBar() {
        return find(panel, JScrollPane.class).getVerticalScrollBar();
    }

    private static <T> T find(Container parent, Class<T> type) {
        for (Component c : parent.getComponents()) {
            if (type.isInstance(c)) {
                return type.cast(c);
            }
            if (c instanceof Container container) {
                T result = find(container, type);
                if (result != null) {
                    return result;
                }
            }
        }
        return null;
    }

    private String getText() throws Exception {
        String[] result = new String[1];
        if (SwingUtilities.isEventDispatchThread()) {
            return textPane().getDocument().getText(0, textPane().getDocument().getLength());
        }
        onEdt(() -> result[0] = getText());
        return result[0];
    }

    private boolean isAtBottom() throws Exception {
        boolean[] result = new boolean[1];
        onEdt(() -> {
            JScrollBar bar = scrollBar();
            result[0] = bar.getMaximum() > bar.getVisibleAmount()
                    && bar.getValue() + bar.getVisibleAmount() == bar.getMaximum();
        });
        return result[0];
    }

    private String firstVisibleLine() throws Exception {
        int offset = textPane().viewToModel2D(textPane().getVisibleRect().getLocation());
        return getText().substring(offset).split("\n")[0];
    }

    private Rectangle2D position(int offset) throws Exception {
        return textPane().modelToView2D(offset);
    }

    private void click(int offset) throws Exception {
        Rectangle2D r = position(offset);
        clickAt((int) r.getX() + 1, (int) r.getCenterY());
    }

    private void clickAt(int x, int y) {
        textPane().dispatchEvent(new MouseEvent(textPane(), MouseEvent.MOUSE_CLICKED,
                System.currentTimeMillis(), 0, x, y, 1, false, MouseEvent.BUTTON1));
    }

    private static void assertNotFocusable(Component c) {
        assertFalse(c.getClass().getName(), c.isFocusable());
        if (c instanceof Container container) {
            for (Component child : container.getComponents()) {
                assertNotFocusable(child);
            }
        }
    }

}
