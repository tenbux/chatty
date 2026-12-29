package chatty.gui.components.activity;

import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.function.IntSupplier;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;

/**
 * Keeps a scrolled up chat in place when the activity panel takes space from
 * it.
 *
 * Any other listener that changes the scroll position on resize must be added
 * between creating this and calling {@link #addRestoreListener()}, since
 * listeners are called in the order they were added.
 */
public class ScrollPositionKeeper {

    /**
     * How close to the end still counts as not scrolled up.
     */
    private static final int END_MARGIN = 20;

    private final JScrollPane chat;
    private final IntSupplier panelHeight;
    private final boolean insertTop;

    private int lastPanelHeight;
    private int lastChatHeight;
    private boolean shouldRestore;
    private int position;

    /**
     * @param chat The scroll pane of the chat
     * @param panelHeight Provides the current height of the activity panel, 0
     * if closed
     * @param insertTop Whether new messages are added at the top
     */
    public ScrollPositionKeeper(JScrollPane chat, IntSupplier panelHeight, boolean insertTop) {
        this.chat = chat;
        this.panelHeight = panelHeight;
        this.insertTop = insertTop;
        chat.addComponentListener(new ComponentAdapter() {

            @Override
            public void componentResized(ComponentEvent e) {
                remember();
            }

        });
    }

    public void addRestoreListener() {
        chat.addComponentListener(new ComponentAdapter() {

            @Override
            public void componentResized(ComponentEvent e) {
                if (shouldRestore) {
                    chat.getVerticalScrollBar().setValue(position);
                }
            }

        });
    }

    private void remember() {
        int newPanelHeight = panelHeight.getAsInt();
        int removedHeight = Math.max(0, lastChatHeight - chat.getHeight());
        position = chat.getVerticalScrollBar().getValue();
        shouldRestore = newPanelHeight != lastPanelHeight && isScrolledUp(removedHeight);
        lastPanelHeight = newPanelHeight;
        lastChatHeight = chat.getHeight();
    }

    /**
     * @param removedHeight By how much the chat just got smaller, since a chat
     * that was at the end is now that far away from it
     */
    private boolean isScrolledUp(int removedHeight) {
        JScrollBar bar = chat.getVerticalScrollBar();
        if (insertTop) {
            return position > bar.getMinimum() + END_MARGIN;
        }
        return position + bar.getVisibleAmount() + removedHeight < bar.getMaximum() - END_MARGIN;
    }

}
