
package chatty.gui.components.activity;

import chatty.gui.components.activity.ActivityEntry.Kind;
import chatty.gui.components.activity.ActivityEntry.Part;
import chatty.gui.components.textpane.ChatTarget;
import chatty.gui.components.textpane.NoScrollCaret;
import chatty.gui.components.textpane.WrapLabelView;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Point;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.logging.Logger;
import javax.swing.BorderFactory;
import javax.swing.BoundedRangeModel;
import javax.swing.JButton;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.SizeRequirements;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.Caret;
import javax.swing.text.DefaultCaret;
import javax.swing.text.Element;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.ParagraphView;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import javax.swing.text.StyledEditorKit;
import javax.swing.text.View;
import javax.swing.text.ViewFactory;

/**
 * Shows the entries of an {@link ActivityLog}. The text is only updated while
 * the panel is showing, and none of its components take keyboard focus.
 *
 * <p>EDT only.
 */
public class ActivityPanel extends JPanel {

    private static final Logger LOGGER = Logger.getLogger(ActivityPanel.class.getName());

    private static final int MIN_HEIGHT = 60;
    private static final int HANDLE_HEIGHT = 4;
    private static final int UPDATE_DELAY = 100;
    private static final int HINT_DURATION = 3000;

    /**
     * Laying out long non-Latin entries takes over a millisecond each, so a
     * full list is added in several steps to not block the GUI.
     */
    private static final int MAX_ADDED_PER_UPDATE = 50;

    private static final DateTimeFormatter TIME_FORMAT
            = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    /**
     * Attribute key for the username that a click on the text refers to.
     */
    private static final Object USERNAME = new Object();

    /**
     * Receives what the user does in the panel. Not called for changes made
     * through the panel's setters.
     */
    public interface Listener {

        void nameClicked(String username);

        /**
         * @param target the line in chat to show
         * @return false if the line isn't in chat
         */
        boolean jumpRequested(ChatTarget target);

        void copyRequested(String text);

        void hiddenKindsChanged(Set<Kind> hidden);

        void heightChanged(int height);

        void closed();

    }

    private final ActivityLog log;
    private final Listener listener;
    private final IntSupplier maxHeight;

    private final JTextPane text = new JTextPane();
    private final JScrollPane scroll = new JScrollPane(text,
            JScrollPane.VERTICAL_SCROLLBAR_ALWAYS, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    private final Timer updateTimer = new Timer(UPDATE_DELAY, e -> updateIfShowing());
    private final JLabel hint = new JLabel();
    private final Timer hintTimer = new Timer(HINT_DURATION, e -> hint.setText(""));

    private Set<Kind> hiddenKinds = EnumSet.noneOf(Kind.class);
    private int panelHeight = MIN_HEIGHT;
    private boolean isOutdated;

    /**
     * The entries in the document, one paragraph each.
     */
    private List<ActivityEntry> shownEntries = new ArrayList<>();

    private boolean isFollowing = true;
    private boolean isRebuilding;
    private boolean isMouseDown;
    private int lastScrollMaximum;
    private int lastScrollExtent;

    /**
     * @param log the entries to show
     * @param listener informed about what the user does in the panel
     * @param maxHeight the current maximum height of the panel in pixels
     */
    public ActivityPanel(ActivityLog log, Listener listener, IntSupplier maxHeight) {
        super(new BorderLayout());
        this.log = log;
        this.listener = listener;
        this.maxHeight = maxHeight;

        updateTimer.setRepeats(false);
        hintTimer.setRepeats(false);

        NoScrollCaret caret = new SelectionCaret();
        caret.setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
        text.setCaret(caret);
        // By default only shown while focused, which the text never is
        caret.setSelectionVisible(true);
        text.setEditorKit(new WrapEditorKit());
        text.setEditable(false);
        MouseAdapter textMouseListener = new MouseAdapter() {

            /**
             * What was pressed first, since the rows can move until the click or
             * between the two clicks of a double click.
             */
            private ActivityEntry firstPressed;
            private String firstPressedName;

            @Override
            public void mousePressed(MouseEvent e) {
                if (isSelectButton(e)) {
                    isMouseDown = true;
                    if (e.getClickCount() == 1) {
                        firstPressed = getEntry(e.getPoint());
                        firstPressedName = getUsername(e.getPoint());
                    }
                }
                openMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    isMouseDown = false;
                    if (isOutdated) {
                        updateIfShowing();
                    }
                }
                openMenu(e);
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (!isSelectButton(e)) {
                    return;
                }
                if (firstPressedName != null) {
                    listener.nameClicked(firstPressedName);
                } else if (e.getClickCount() == 2 && firstPressed != null) {
                    // The double click also selected a word
                    clearSelection();
                    jumpTo(firstPressed);
                }
            }

            private void openMenu(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    JPopupMenu menu = createEntryMenu(e.getPoint());
                    if (menu != null) {
                        menu.show(text, e.getX(), e.getY());
                    }
                }
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                text.setCursor(Cursor.getPredefinedCursor(getUsername(e.getPoint()) != null
                        ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            }

        };
        text.addMouseListener(textMouseListener);
        text.addMouseMotionListener(textMouseListener);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().getModel().addChangeListener(e -> scrollChanged());

        JPanel top = new JPanel(new BorderLayout());
        top.add(createHandle(), BorderLayout.NORTH);
        top.add(createHeader(), BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);

        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) {
                isMouseDown = false;
                if (isOutdated) {
                    updateIfShowing();
                }
            }
        });
        disableFocus(this);
    }

    private JPanel createHeader() {
        JButton filterButton = new JButton("Filter");
        filterButton.addActionListener(e -> createFilterMenu().show(filterButton, 0, filterButton.getHeight()));
        JButton closeButton = new JButton("\u00d7");
        closeButton.setToolTipText("Close");
        closeButton.addActionListener(e -> listener.closed());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 2, 0));
        buttons.add(filterButton);
        buttons.add(closeButton);

        JLabel title = new JLabel("Activity");
        title.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 4));
        JPanel header = new JPanel(new BorderLayout());
        header.add(title, BorderLayout.WEST);
        header.add(hint, BorderLayout.CENTER);
        header.add(buttons, BorderLayout.EAST);
        return header;
    }

    private JPopupMenu createFilterMenu() {
        JPopupMenu menu = new JPopupMenu();
        for (Kind kind : Kind.values()) {
            JCheckBoxMenuItem item = new JCheckBoxMenuItem(kind.label, !hiddenKinds.contains(kind));
            item.addActionListener(e -> {
                Set<Kind> changed = EnumSet.copyOf(hiddenKinds);
                if (item.isSelected()) {
                    changed.remove(kind);
                } else {
                    changed.add(kind);
                }
                setHiddenKinds(changed);
                listener.hiddenKindsChanged(EnumSet.copyOf(changed));
            });
            menu.add(item);
        }
        disableFocus(menu);
        return menu;
    }

    /**
     * @param point the location in the text the menu is for
     * @return the menu, or null if there is nothing it could be used for
     */
    JPopupMenu createEntryMenu(Point point) {
        ActivityEntry entry = getEntry(point);
        String selected = text.getSelectedText();
        if (entry == null && selected == null) {
            return null;
        }
        JPopupMenu menu = new JPopupMenu();
        if (selected != null) {
            addMenuItem(menu, "Copy", () -> listener.copyRequested(selected));
        } else {
            addMenuItem(menu, "Copy line", () -> listener.copyRequested(formatTime(entry) + entry.text()));
        }
        if (entry != null) {
            addMenuItem(menu, "Go to message", () -> jumpTo(entry));
        }
        disableFocus(menu);
        return menu;
    }

    private static void addMenuItem(JPopupMenu menu, String label, Runnable action) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(e -> action.run());
        menu.add(item);
    }

    private void jumpTo(ActivityEntry entry) {
        boolean isFound = entry.target() != null && listener.jumpRequested(entry.target());
        hint.setText(isFound ? "" : "No longer in chat");
        hintTimer.restart();
    }

    private void clearSelection() {
        text.getCaret().setDot(text.getCaret().getDot());
    }

    /**
     * On macOS, Ctrl and the left button open the context menu.
     */
    private static boolean isSelectButton(MouseEvent e) {
        return SwingUtilities.isLeftMouseButton(e) && !e.isControlDown() && !e.isPopupTrigger();
    }

    private JPanel createHandle() {
        JPanel handle = new JPanel();
        handle.setPreferredSize(new Dimension(0, HANDLE_HEIGHT));
        handle.setCursor(Cursor.getPredefinedCursor(Cursor.N_RESIZE_CURSOR));
        MouseAdapter dragListener = new MouseAdapter() {

            private int startY;
            private int startHeight;
            private boolean isDragged;

            @Override
            public void mousePressed(MouseEvent e) {
                startY = e.getYOnScreen();
                startHeight = getLimitedHeight();
                isDragged = false;
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                isDragged = true;
                setPanelHeight(startHeight + startY - e.getYOnScreen());
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (isDragged) {
                    listener.heightChanged(getLimitedHeight());
                }
            }

        };
        handle.addMouseListener(dragListener);
        handle.addMouseMotionListener(dragListener);
        return handle;
    }

    private static void disableFocus(Component component) {
        component.setFocusable(false);
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                disableFocus(child);
            }
        }
    }

    /**
     * @param hidden the kinds of entries to leave out
     */
    public void setHiddenKinds(Set<Kind> hidden) {
        if (!hiddenKinds.equals(hidden)) {
            hiddenKinds = EnumSet.noneOf(Kind.class);
            hiddenKinds.addAll(hidden);
            entriesChanged();
        }
    }

    /**
     * @param height the wanted height in pixels, limited to the allowed range
     * when the panel is laid out
     */
    public void setPanelHeight(int height) {
        panelHeight = height;
        revalidate();
    }

    public void setStyles(Font font, Color foreground, Color background) {
        text.setBackground(background);
        if (!font.equals(text.getFont()) || !foreground.equals(text.getForeground())) {
            text.setFont(font);
            text.setForeground(foreground);
            // The styles are part of the text, so it has to be added again
            text.setText("");
            shownEntries = new ArrayList<>();
            entriesChanged();
        }
    }

    /**
     * Has to be called after the log was changed. The text is updated shortly
     * after, or when the panel is next shown.
     */
    public void entriesChanged() {
        isOutdated = true;
        if (isShowing() && !updateTimer.isRunning()) {
            updateTimer.start();
        }
    }

    /**
     * Stops updating the text until the next change.
     */
    public void cleanUp() {
        updateTimer.stop();
        hintTimer.stop();
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(super.getPreferredSize().width, getLimitedHeight());
    }

    private int getLimitedHeight() {
        return Math.max(MIN_HEIGHT, Math.min(panelHeight, maxHeight.getAsInt()));
    }

    private void updateIfShowing() {
        // Moving the text would change what is being selected
        if (isShowing() && !isMouseDown) {
            rebuild();
        }
    }

    /**
     * Changes the text to match the current entries. Entries that are already
     * shown are not laid out again. If many are missing, only the newest of
     * them are added and another update is started for the others.
     */
    void rebuild() {
        updateTimer.stop();
        isOutdated = false;

        List<ActivityEntry> entries = log.getEntries(hiddenKinds);
        boolean isComplete = limitAdded(entries);

        List<ActivityEntry> previousEntries = new ArrayList<>(shownEntries);
        int firstVisible = getFirstVisibleIndex();
        int firstVisibleOffset = text.getVisibleRect().y - getEntryY(firstVisible);

        Caret caret = text.getCaret();
        TextPosition selectionStart = getTextPosition(caret.getMark());
        TextPosition selectionEnd = getTextPosition(caret.getDot());

        isRebuilding = true;
        try {
            changeText(entries);
            restoreSelection(selectionStart, selectionEnd);
            scroll.validate();
            if (isFollowing) {
                scrollToBottom();
            } else {
                int index = findEntry(previousEntries, firstVisible, entries);
                // The offset only fits the entry that it was measured for
                boolean isSame = index >= 0
                        && isSameEntry(previousEntries.get(firstVisible), entries.get(index));
                int y = getEntryY(Math.max(index, 0)) + (isSame ? firstVisibleOffset : 0);
                scroll.getVerticalScrollBar().setValue(y);
            }
        }
        catch (BadLocationException ex) {
            LOGGER.warning("Failed to update activity entries: " + ex);
        }
        finally {
            isRebuilding = false;
        }
        rememberScrollSize();
        if (!isComplete) {
            entriesChanged();
        }
    }

    /**
     * @param offset in the text of the entry
     */
    private record TextPosition(ActivityEntry entry, int offset) {
    }

    private TextPosition getTextPosition(int offset) {
        Element root = text.getDocument().getDefaultRootElement();
        int index = root.getElementIndex(offset);
        return index < shownEntries.size()
                ? new TextPosition(shownEntries.get(index), offset - root.getElement(index).getStartOffset())
                : null;
    }

    private void restoreSelection(TextPosition start, TextPosition end) {
        if (start == null || end == null || start.equals(end)) {
            return;
        }
        int startOffset = getOffset(start);
        int endOffset = getOffset(end);
        if (startOffset == -1 || endOffset == -1) {
            clearSelection();
        } else {
            text.getCaret().setDot(startOffset);
            text.getCaret().moveDot(endOffset);
        }
    }

    /**
     * @return the offset in the document, or -1 if the entry isn't shown
     */
    private int getOffset(TextPosition position) {
        for (int i = 0; i < shownEntries.size(); i++) {
            if (isSameEntry(shownEntries.get(i), position.entry())) {
                Element paragraph = text.getDocument().getDefaultRootElement().getElement(i);
                return Math.min(paragraph.getStartOffset() + position.offset(), paragraph.getEndOffset() - 1);
            }
        }
        return -1;
    }

    /**
     * Removes the oldest entries that aren't shown yet, if there are too many
     * of them to add at once.
     *
     * @return false if any were removed
     */
    private boolean limitAdded(List<ActivityEntry> entries) {
        Set<ActivityEntry> shown = toIdentitySet(shownEntries);
        int added = 0;
        boolean isComplete = true;
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (!shown.contains(entries.get(i)) && ++added > MAX_ADDED_PER_UPDATE) {
                entries.remove(i);
                isComplete = false;
            }
        }
        return isComplete;
    }

    private static Set<ActivityEntry> toIdentitySet(List<ActivityEntry> entries) {
        Set<ActivityEntry> result = Collections.newSetFromMap(new IdentityHashMap<>());
        result.addAll(entries);
        return result;
    }

    /**
     * Removes the entries that aren't in the given list and adds the ones that
     * aren't shown yet. The log never changes the order of its entries.
     */
    private void changeText(List<ActivityEntry> entries) throws BadLocationException {
        Set<ActivityEntry> wanted = toIdentitySet(entries);
        for (int i = shownEntries.size() - 1; i >= 0; i--) {
            if (!wanted.contains(shownEntries.get(i))) {
                removeEntry(i);
            }
        }
        for (int start = 0; start < entries.size(); start++) {
            ActivityEntry next = start < shownEntries.size() ? shownEntries.get(start) : null;
            int end = start;
            while (end < entries.size() && entries.get(end) != next) {
                end++;
            }
            if (end > start) {
                insertEntries(start, entries.subList(start, end));
                start = end;
            }
        }
    }

    private void removeEntry(int index) throws BadLocationException {
        StyledDocument doc = text.getStyledDocument();
        Element paragraph = doc.getDefaultRootElement().getElement(index);
        int start = paragraph.getStartOffset();
        int end = paragraph.getEndOffset();
        if (index == shownEntries.size() - 1) {
            // The last entry has no line break of its own, so remove the one
            // before it
            start = Math.max(0, start - 1);
            end = doc.getLength();
        }
        doc.remove(start, end - start);
        shownEntries.remove(index);
    }

    /**
     * Every insert lays out the whole paragraph again, so all line breaks are
     * added first, which only affects the text next to them once.
     */
    private void insertEntries(int index, List<ActivityEntry> added) throws BadLocationException {
        StyledDocument doc = text.getStyledDocument();
        MutableAttributeSet regular = createRegularAttributes();
        boolean isLast = index == shownEntries.size();
        // An empty document already has one paragraph
        int lineBreaks = shownEntries.isEmpty() ? added.size() - 1 : added.size();
        int start = isLast ? doc.getLength()
                : doc.getDefaultRootElement().getElement(index).getStartOffset();
        doc.insertString(start, "\n".repeat(lineBreaks), regular);
        shownEntries.addAll(index, added);

        for (int i = 0; i < added.size(); i++) {
            ActivityEntry entry = added.get(i);
            int offset = doc.getDefaultRootElement().getElement(index + i).getStartOffset();
            String time = formatTime(entry);
            doc.insertString(offset, time, regular);
            offset += time.length();
            for (Part part : entry.parts()) {
                String partText = toSingleLine(part.text());
                doc.insertString(offset, partText, getAttributes(part, regular));
                offset += partText.length();
            }
        }
    }

    private static String formatTime(ActivityEntry entry) {
        return TIME_FORMAT.format(Instant.ofEpochMilli(entry.time())) + " ";
    }

    private MutableAttributeSet createRegularAttributes() {
        MutableAttributeSet result = new SimpleAttributeSet();
        Font font = text.getFont();
        StyleConstants.setFontFamily(result, font.getFamily());
        StyleConstants.setFontSize(result, font.getSize());
        StyleConstants.setBold(result, font.isBold());
        StyleConstants.setItalic(result, font.isItalic());
        StyleConstants.setForeground(result, text.getForeground());
        return result;
    }

    private static AttributeSet getAttributes(Part part, AttributeSet regular) {
        if (part.username() == null) {
            return regular;
        }
        MutableAttributeSet result = new SimpleAttributeSet(regular);
        StyleConstants.setUnderline(result, true);
        result.addAttribute(USERNAME, part.username());
        return result;
    }

    /**
     * Each entry has to be a single paragraph, so entries can be found by the
     * paragraph's index.
     */
    private static String toSingleLine(String text) {
        return text.replace('\n', ' ').replace('\r', ' ');
    }

    private int getFirstVisibleIndex() {
        int offset = text.viewToModel2D(text.getVisibleRect().getLocation());
        return text.getDocument().getDefaultRootElement().getElementIndex(offset);
    }

    private int getEntryY(int index) {
        try {
            Element paragraph = text.getDocument().getDefaultRootElement().getElement(index);
            Rectangle2D r = paragraph != null ? text.modelToView2D(paragraph.getStartOffset()) : null;
            return r != null ? (int) r.getY() : 0;
        }
        catch (BadLocationException ex) {
            LOGGER.warning("Failed to find activity entry: " + ex);
            return 0;
        }
    }

    /**
     * Finds the entry at the given index of the previous list in the current
     * list, or the next one that is still there.
     *
     * @return the index in the current list, or -1 if none was found
     */
    private static int findEntry(List<ActivityEntry> previous, int previousIndex, List<ActivityEntry> current) {
        for (int i = previousIndex; i < previous.size(); i++) {
            for (int j = 0; j < current.size(); j++) {
                if (isSameEntry(previous.get(i), current.get(j))) {
                    return j;
                }
            }
        }
        return -1;
    }

    private static boolean isSameEntry(ActivityEntry a, ActivityEntry b) {
        return a == b || (a.key() != null && a.kind() == b.kind() && a.key().equals(b.key()));
    }

    /**
     * Resizing the panel also moves the scrollbar, so only a move without a
     * change in size counts as the user scrolling.
     */
    private void scrollChanged() {
        if (isRebuilding) {
            return;
        }
        BoundedRangeModel model = scroll.getVerticalScrollBar().getModel();
        boolean isResized = model.getMaximum() != lastScrollMaximum || model.getExtent() != lastScrollExtent;
        rememberScrollSize();
        if (!isResized) {
            isFollowing = model.getValue() + model.getExtent() >= model.getMaximum();
        }
        else if (isFollowing) {
            scrollToBottom();
        }
    }

    private void rememberScrollSize() {
        BoundedRangeModel model = scroll.getVerticalScrollBar().getModel();
        lastScrollMaximum = model.getMaximum();
        lastScrollExtent = model.getExtent();
    }

    private void scrollToBottom() {
        BoundedRangeModel model = scroll.getVerticalScrollBar().getModel();
        model.setValue(model.getMaximum() - model.getExtent());
    }

    /**
     * The entry at the given point, or null if the point is below the last one.
     */
    private ActivityEntry getEntry(Point point) {
        Element root = text.getDocument().getDefaultRootElement();
        int index = root.getElementIndex(text.viewToModel2D(point));
        if (index >= shownEntries.size()) {
            return null;
        }
        try {
            Rectangle2D end = text.modelToView2D(root.getElement(index).getEndOffset() - 1);
            return end != null && point.y <= end.getMaxY() ? shownEntries.get(index) : null;
        }
        catch (BadLocationException ex) {
            LOGGER.warning("Failed to find activity entry: " + ex);
            return null;
        }
    }

    /**
     * The username at the given point, or null if there is no name directly at
     * that point.
     */
    private String getUsername(Point point) {
        int offset = text.viewToModel2D(point);
        // The closest position can be on either side of the character
        for (int i = offset; i >= Math.max(0, offset - 1); i--) {
            Object username = text.getStyledDocument().getCharacterElement(i).getAttributes().getAttribute(USERNAME);
            if (username != null && isCharacterAt(i, point)) {
                return (String) username;
            }
        }
        return null;
    }

    private boolean isCharacterAt(int offset, Point point) {
        try {
            Rectangle2D start = text.modelToView2D(offset);
            Rectangle2D end = text.modelToView2D(offset + 1);
            if (start == null || end == null) {
                return false;
            }
            double left = Math.min(start.getX(), end.getX());
            double right = Math.max(start.getX(), end.getX());
            if (start.getY() != end.getY()) {
                // Last character before the line wraps
                left = start.getX();
                right = text.getWidth();
            }
            return point.x >= left && point.x <= right
                    && point.y >= start.getMinY() && point.y <= start.getMaxY();
        }
        catch (BadLocationException ex) {
            LOGGER.warning("Failed to find activity text: " + ex);
            return false;
        }
    }

    /**
     * Keeps the selection when the context menu is opened.
     */
    private static class SelectionCaret extends NoScrollCaret {

        @Override
        public void mousePressed(MouseEvent e) {
            if (isSelectButton(e)) {
                super.mousePressed(e);
            }
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            if (isSelectButton(e)) {
                super.mouseDragged(e);
            }
        }

        @Override
        public void mouseClicked(MouseEvent e) {
            if (isSelectButton(e)) {
                super.mouseClicked(e);
            }
        }

    }

    /**
     * Wraps long words, which would otherwise be cut off.
     */
    private static class WrapEditorKit extends StyledEditorKit {

        @Override
        public ViewFactory getViewFactory() {
            ViewFactory defaultFactory = super.getViewFactory();
            return (Element element) -> switch (element.getName()) {
                case AbstractDocument.ContentElementName -> new WrapLabelView(element);
                case AbstractDocument.ParagraphElementName -> new EntryView(element);
                default -> defaultFactory.create(element);
            };
        }

    }

    /**
     * Skips looking for the longest word to get the minimum width. This
     * measures each character on its own, which takes seconds for a full list
     * of non-Latin text, and the text is always wrapped to the panel's width.
     */
    private static class EntryView extends ParagraphView {

        EntryView(Element element) {
            super(element);
        }

        @Override
        protected SizeRequirements calculateMinorAxisRequirements(int axis, SizeRequirements r) {
            SizeRequirements result = r != null ? r : new SizeRequirements();
            result.minimum = 0;
            result.preferred = (int) layoutPool.getPreferredSpan(axis);
            result.maximum = Integer.MAX_VALUE;
            result.alignment = 0.5f;
            return result;
        }

    }

}
