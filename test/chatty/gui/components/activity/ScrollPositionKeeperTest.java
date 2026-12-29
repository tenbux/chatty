package chatty.gui.components.activity;

import java.awt.Dimension;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ScrollPositionKeeperTest {

    private static final int CHAT_HEIGHT = 500;
    private static final int CONTENT_HEIGHT = 5000;

    private JScrollPane chat;
    private int panelHeight;

    @Test
    public void test_panelOpened_scrolledUp_keepsPosition() throws Exception {
        create(false);
        scrollTo(1000);
        openPanel(200);
        assertEquals(1000, getPosition());
    }

    @Test
    public void test_panelEnlarged_scrolledUp_keepsPosition() throws Exception {
        create(false);
        scrollTo(1000);
        openPanel(100);
        openPanel(110);
        openPanel(150);
        assertEquals(1000, getPosition());
    }

    @Test
    public void test_panelOpened_atEnd_staysAtEnd() throws Exception {
        create(false);
        scrollTo(CONTENT_HEIGHT);
        openPanel(200);
        assertEquals(CONTENT_HEIGHT - 300, getPosition());
    }

    @Test
    public void test_panelOpened_insertTopAtTop_isNotRestored() throws Exception {
        create(true);
        scrollTo(0);
        openPanel(200);
        assertEquals(CONTENT_HEIGHT - 300, getPosition());
    }

    @Test
    public void test_otherResize_scrolledUp_isNotRestored() throws Exception {
        create(false);
        scrollTo(1000);
        setChatHeight(300);
        assertEquals(CONTENT_HEIGHT - 300, getPosition());
    }

    /**
     * Uses a chat that scrolls to the end when it gets smaller, like the actual
     * one does.
     */
    private void create(boolean insertTop) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel content = new JPanel();
            content.setPreferredSize(new Dimension(100, CONTENT_HEIGHT));
            chat = new JScrollPane(content, JScrollPane.VERTICAL_SCROLLBAR_ALWAYS,
                    JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
            chat.setBorder(null);
            ScrollPositionKeeper keeper = new ScrollPositionKeeper(chat, () -> panelHeight, insertTop);
            chat.addComponentListener(new ComponentAdapter() {

                @Override
                public void componentResized(ComponentEvent e) {
                    JScrollBar bar = chat.getVerticalScrollBar();
                    bar.setValue(bar.getMaximum());
                }

            });
            keeper.addRestoreListener();
        });
        setChatHeight(CHAT_HEIGHT);
    }

    private void openPanel(int height) throws Exception {
        panelHeight = height;
        setChatHeight(CHAT_HEIGHT - height);
    }

    private void setChatHeight(int height) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            chat.setSize(300, height);
            chat.doLayout();
            chat.getViewport().doLayout();
        });
        // Let the resize event arrive
        SwingUtilities.invokeAndWait(() -> { });
    }

    private void scrollTo(int value) throws Exception {
        SwingUtilities.invokeAndWait(() -> chat.getVerticalScrollBar().setValue(value));
    }

    private int getPosition() throws Exception {
        int[] result = new int[1];
        SwingUtilities.invokeAndWait(() -> result[0] = chat.getVerticalScrollBar().getValue());
        return result[0];
    }

}
