
package chatty.gui;

import chatty.Helper;
import chatty.gui.components.SimplePopup;
import chatty.gui.components.textpane.ChannelTextPane;
import chatty.gui.laf.LaF;
import chatty.util.*;
import chatty.util.commands.CustomCommand;
import chatty.util.commands.Parameters;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.text.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyVetoException;
import java.beans.VetoableChangeListener;
import java.util.ArrayList;
import java.util.List;
import java.util.StringTokenizer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Some Utility functions or constants for GUI related stuff
 * 
 * @author tduva
 */
public class GuiUtil {
    
    private static final Logger LOGGER = Logger.getLogger(GuiUtil.class.getName());
    
    public final static Insets NORMAL_BUTTON_INSETS = new Insets(2, 14, 2, 14);
    public final static Insets SMALLER_BUTTON_INSETS = new Insets(0, 4, 0, 4);
    public final static Insets SPECIAL_BUTTON_INSETS = new Insets(2, 12, 2, 6);
    public final static Insets SPECIAL_SMALL_BUTTON_INSETS = new Insets(-1, 12, -1, 6);
    
    private static final String CLOSE_DIALOG_ACTION_MAP_KEY = "CLOSE_DIALOG_ACTION_MAP_KEY";
    private static final KeyStroke ESCAPE_STROKE = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);
    // Meta only, since Ctrl+W is the default hotkey for closing a tab
    static final KeyStroke MAC_CLOSE_STROKE = KeyStroke.getKeyStroke(KeyEvent.VK_W, KeyEvent.META_DOWN_MASK);
    
    private static final int FOCUS_RECOVERY_DELAY_MS = 250;
    private static final int FOCUS_RECOVERY_HELPER_MS = 100;
    
    public static void smallButtonInsets(AbstractButton button) {
        button.setMargin(LaF.defaultButtonInsets() ? null : new Insets(-1, 10, -1, 10));
    }
    
    public static void smallButtonInsetsSquare(AbstractButton button) {
        button.setMargin(LaF.defaultButtonInsets() ? null : new Insets(0, 0, 0, 0));
    }
    
    public static void installEscapeCloseOperation(final JDialog dialog) {
        installCloseKeys(dialog.getRootPane(), dialog);
    }

    public static void installEscapeCloseOperation(final JFrame frame) {
        installCloseKeys(frame.getRootPane(), frame);
    }

    private static void installCloseKeys(JRootPane root, Window window) {
        Action closingAction = new AbstractAction() {

            @Override
            public void actionPerformed(ActionEvent e) {
                window.dispatchEvent(
                        new WindowEvent(window, WindowEvent.WINDOW_CLOSING
                        ));
            }
        };

        InputMap inputMap = root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        inputMap.put(ESCAPE_STROKE, CLOSE_DIALOG_ACTION_MAP_KEY);
        if (MiscUtil.OS_MAC) {
            inputMap.put(MAC_CLOSE_STROKE, CLOSE_DIALOG_ACTION_MAP_KEY);
        }
        root.getActionMap().put(CLOSE_DIALOG_ACTION_MAP_KEY, closingAction);
    }
    
    /**
     * Shows a JOptionPane that doesn't steal focus when opened, but is
     * focusable afterwards.
     * 
     * @param parent The parent Component
     * @param title The title
     * @param message The message
     * @param messageType The type of message as in JOptionPane
     * @param optionType The option type as in JOptionPane
     * @param options The options as in JOptionPane
     * @return The selected option or -1 if none was selected
     */
    public static int showNonAutoFocusOptionPane(Component parent, String title, String message,
            int messageType, int optionType, Object[] options) {
        JOptionPane p = new JOptionPane(message, messageType, optionType);
        p.setOptions(options);
        final JDialog d = p.createDialog(parent, title);
        setNonAutoFocus(d);
        d.setVisible(true);
        // Find index of result
        Object value = p.getValue();
        for (int i = 0; i < options.length; i++) {
            if (options[i] == value) {
                return i;
            }
        }
        return -1;
    }
    
    /**
     * Configure the given window to not take focus immediately. It will be
     * able to take focus afterwards.
     * 
     * @param w 
     */
    public static void setNonAutoFocus(Window w) {
        w.setAutoRequestFocus(false);
        w.setFocusableWindowState(false);
        // Make focusable after showing the dialog, so that it can be focused
        // by the user, but doesn't steal focus from the user when it opens.
        SwingUtilities.invokeLater(() -> w.setFocusableWindowState(true));
    }
    
    public static void showNonModalMessage(Component parent, String title, String message, int type) {
        showNonModalMessage(parent, title, message, type, false);
    }
    
    public static void showNonModalMessage(Component parent, String title, String message, int type, boolean allowHtml) {
        if (!allowHtml) {
            message = Helper.htmlspecialchars_encode(message);
        }
        message = "<html><body style='font-family: Monospaced;width:400px;'>"+message;
        JOptionPane pane = new JOptionPane(message, type);
        JDialog dialog = pane.createDialog(parent, title);
        dialog.setModal(false);
        dialog.setVisible(true);
    }
    
    /**
     * Checks if the given {@code Point} is on a screen. The point can be moved
     * horizontally before checking by specifying a {@code xOffset}. The
     * original point is not modified.
     * 
     * @param p The {@code Point} to check
     * @param xOffset The horizontal offset in pixels
     * @return {@code true} if the point is on screen, {@code false} otherwise
     */
    public static boolean isPointOnScreen(Point p, int xOffset, int yOffset) {
        Point moved = new Point(p.x + xOffset, p.y + yOffset);
        return isPointOnScreen(moved);
    }
    
    /**
     * Checks if the given {@code Point} is on a screen.
     * 
     * @param p The {@code Point} to check
     * @return {@code true} if the point is on screen, {@code false} otherwise
     */
    public static boolean isPointOnScreen(Point p) {
        GraphicsDevice[] screens = GraphicsEnvironment
                .getLocalGraphicsEnvironment().getScreenDevices();
        for (GraphicsDevice screen : screens) {
            if (screen.getDefaultConfiguration().getBounds().contains(p)) {
                return true;
            }
        }
        return false;
    }
    
    private static final int MOUSE_LOCATION_HGAP = 60;
    
    public static void setLocationToMouse(Component c) {
        // Check might still be useful, even if this config is not used
        if (c.getGraphicsConfiguration() == null) {
            return;
        }
        // Use screen the mouse is on
        Rectangle screen = getEffectiveScreenBounds(MouseInfo.getPointerInfo().getDevice().getDefaultConfiguration());
        Point mouseLocation = new Point(MouseInfo.getPointerInfo().getLocation());
        int width = c.getWidth();
        int height = c.getHeight();
        
        // Move to left side by default
        mouseLocation.translate(- width - MOUSE_LOCATION_HGAP, - height/2);
        
        // Top boundary
        if (mouseLocation.y < screen.y) {
            mouseLocation.y = screen.y;
        }
        // Bottom boundary
        if (mouseLocation.y + height > screen.y + screen.height) {
            mouseLocation.y = screen.y + screen.height - height;
        }
        // Left boundary
        if (mouseLocation.x < screen.x) {
            mouseLocation.x += width + MOUSE_LOCATION_HGAP*2;
        }
        // Right boundary
        if (mouseLocation.x + width > screen.x + screen.width) {
            mouseLocation.x -= width + MOUSE_LOCATION_HGAP*2;
        }
        
        c.setLocation(mouseLocation);
    }
    
    /**
     * Changes the given x,y position (if necessary) so that an object with the
     * given Dimension would stay within the given bounds Rectangle (if the
     * coordinates refer to the upper left corner).
     * 
     * @param bounds
     * @param size
     * @param x
     * @param y
     * @return A new Point object containing the changed coordinates
     */
    public static Point getLocationWithinBounds(Rectangle bounds, Dimension size, int x, int y) {
        // Bottom
        if (y + size.height > bounds.y + bounds.height) {
            y = bounds.y + bounds.height - size.height;
        }
        
        // Top (after Bottom, to ensure access to titlebar)
        if (y < bounds.y) {
            y = bounds.y;
        }
        
        // Right
        if (x + size.width > bounds.x + bounds.width) {
            x = bounds.x + bounds.width - size.width;
        }
        
        // Left
        if (x < bounds.x) {
            x = bounds.x;
        }
        
        return new Point(x, y);
    }
    
    /**
     * Set the location of the given Window to be centered on the given
     * Component. The difference to window.setLocationRelativeTo() is that it
     * doesn't move the window horizontally when moving it vertically.
     *
     * @param w
     * @param source 
     */
    public static void setLocationRelativeTo(Window w, Component source) {
        if (source == null || !source.isShowing()) {
            w.setLocationRelativeTo(source);
            return;
        }
        Dimension wSize = w.getSize();
        Dimension sourceSize = source.getSize();
        Point location = source.getLocationOnScreen();
        int x = location.x + (sourceSize.width / 2) - (wSize.width / 2);
        int y = location.y + (sourceSize.height / 2) - (wSize.height / 2);
        
        Rectangle bounds = getEffectiveScreenBounds(source);
        w.setLocation(getLocationWithinBounds(bounds, w.getSize(), x, y));
    }
    
    /**
     * Get the bounds for the given GraphicsConfiguration, with insets (e.g.
     * taskbar) removed.
     * 
     * @param config
     * @return 
     */
    public static Rectangle getEffectiveScreenBounds(GraphicsConfiguration config) {
        Rectangle bounds = new Rectangle(config.getBounds());
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(config);
        Debugging.println("screenbounds", "%s %s", bounds, insets);
        bounds.x += insets.left;
        bounds.y += insets.top;
        bounds.width -= insets.right + insets.left;
        bounds.height -= insets.bottom + insets.top;
        return bounds;
    }
    
    /**
     * Get the bounds of the screen of the given Component, with screen insets
     * (e.g. taskbar) removed.
     * 
     * @param c
     * @return 
     */
    public static Rectangle getEffectiveScreenBounds(Component c) {
        GraphicsConfiguration config = c.getGraphicsConfiguration();
        if (config == null) {
            return null;
        }
        return getEffectiveScreenBounds(config);
    }
    
    /**
     * Moves the window very quickly to create a shaking effect, ending on the
     * original location. Uses Thread.sleep() so length should not be too high.
     *
     * @param window The window to shake
     * @param intensity The distance the window will move
     * @param length The number of iterations of the shaking effect
     */
    public static void shake(Window window, int intensity, int length) {
        Point original = window.getLocation();
        for (int i=0;i<length;i++) {
            try {
                // Using Thread.sleep() is not ideal because it freezes the GUI,
                // but it's really short
                Thread.sleep(50);
                window.setLocation(original.x+intensity, original.y);
                Thread.sleep(10);
                window.setLocation(original.x, original.y-intensity);
                Thread.sleep(10);
                window.setLocation(original.x-intensity, original.y+intensity);
                Thread.sleep(10);
                window.setLocation(original);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                // No action required
            }
        }
    }
    
    public static GridBagConstraints makeGbc(int x, int y, int w, int h) {
        return makeGbc(x, y, w, h, GridBagConstraints.EAST);
    }
    
    public static GridBagConstraints makeGbc(int x, int y, int w, int h, int anchor) {
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = x;
        gbc.gridy = y;
        gbc.gridwidth = w;
        gbc.gridheight = h;
        gbc.anchor = anchor;
        gbc.insets = new Insets(5, 5, 5, 5);
        return gbc;
    }
    
    public static JPanel northWrap(JPanel panel) {
        JPanel container = new JPanel(new BorderLayout());
        container.add(panel, BorderLayout.NORTH);
        return container;
    }

    /**
     * Detect retina display.
     * 
     * https://stackoverflow.com/questions/20767708/how-do-you-detect-a-retina-display-in-java
     * 
     * @return 
     */
    public static boolean hasRetinaDisplay() {
        Object obj = Toolkit.getDefaultToolkit().getDesktopProperty(
                "apple.awt.contentScaleFactor");
        if (obj instanceof Float) {
            int scale = ((Float)obj).intValue();
            return (scale == 2); // 1 indicates a regular mac display.
        }
        return false;
    }
    
    /**
     * Recursively set the font size of the given component and all
     * subcomponents.
     * 
     * @param fontSize
     * @param component 
     */
    public static void setFontSize(float fontSize, Component component) {
        if (fontSize <= 0) {
            return;
        }
        if (component instanceof Container) {
            synchronized(component.getTreeLock()) {
                for (Component c : ((Container) component).getComponents()) {
                    GuiUtil.setFontSize(fontSize, c);
                }
            }
        }
        component.setFont(component.getFont().deriveFont(fontSize));
    }
    
    /**
     * Returns the current sort keys of the given table encoded in a String.
     * 
     * <p>This is intended to be used together with
     * {@link setSortingForTable(JTable, String)}.</p>
     *
     * @param table
     * @return 
     */
    public static String getSortingFromTable(JTable table) {
        List<? extends RowSorter.SortKey> keys = table.getRowSorter().getSortKeys();
        StringBuilder result = new StringBuilder();
        for (RowSorter.SortKey key : keys) {
            int order = 0;
            if (key.getSortOrder() == SortOrder.ASCENDING) {
                order = 1;
            } else if (key.getSortOrder() == SortOrder.DESCENDING) {
                order = 2;
            }
            result.append(String.format("%s:%s;", key.getColumn(), order));
        }
        return result.toString();
    }
    
    /**
     * Sets the sort keys for the RowSorter of the given JTable. Doesn't change
     * the sorting if the sorting parameter doesn't contain any valid sort key.
     * 
     * <p>This is intended to be used together with
     * {@link getSortingFromTable(JTable)}.</p>
     *
     * @param table
     * @param sorting 
     */
    public static void setSortingForTable(JTable table, String sorting) {
        List<RowSorter.SortKey> keys = new ArrayList<>();
        StringTokenizer t = new StringTokenizer(sorting, ";");
        while (t.hasMoreTokens()) {
            String[] split = t.nextToken().split(":");
            if (split.length == 2) {
                try {
                    int rowId = Integer.parseInt(split[0]);
                    int orderId = Integer.parseInt(split[1]);
                    SortOrder order = switch (orderId) {
                        case 1 -> SortOrder.ASCENDING;
                        case 2 -> SortOrder.DESCENDING;
                        default -> SortOrder.UNSORTED;
                    };
                    keys.add(new RowSorter.SortKey(rowId, order));
                } catch (NumberFormatException ex) {
                    // Just don't add anything
                }
            }
        }
        try {
            if (!keys.isEmpty()) {
                table.getRowSorter().setSortKeys(keys);
            }
        } catch (IllegalArgumentException ex) {
            // Don't change sorting
        }
    }
    
    /**
     * Adds the Copy/Paste/Cut shortcuts for Mac (Command instead of Ctrl).
     * 
     * <p>Normally the Look&Feel should do that automatically, but for some
     * reason it doesn't seem to do it.</p>
     */
    public static void addMacKeyboardActions() {
        if (MiscUtil.OS_MAC) {
            addMacKeyboardActionsTo("TextField.focusInputMap");
            addMacKeyboardActionsTo("TextArea.focusInputMap");
            addMacKeyboardActionsTo("TextPane.focusInputMap");
        }
    }
    
    /**
     * Based on: https://stackoverflow.com/a/7253059/2375667
     */
    private static void addMacKeyboardActionsTo(String key) {
        InputMap im = (InputMap) UIManager.get(key);

        // Copy/paste actions
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_C, KeyEvent.META_DOWN_MASK), DefaultEditorKit.copyAction);
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_V, KeyEvent.META_DOWN_MASK), DefaultEditorKit.pasteAction);
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_X, KeyEvent.META_DOWN_MASK), DefaultEditorKit.cutAction);

        // Navigation actions
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, KeyEvent.META_DOWN_MASK), DefaultEditorKit.beginLineAction);
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, KeyEvent.META_DOWN_MASK), DefaultEditorKit.endLineAction);
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, KeyEvent.ALT_DOWN_MASK), DefaultEditorKit.previousWordAction);
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, KeyEvent.ALT_DOWN_MASK), DefaultEditorKit.nextWordAction);

        // Navigation selection actions
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, KeyEvent.META_DOWN_MASK | KeyEvent.SHIFT_DOWN_MASK), DefaultEditorKit.selectionBeginLineAction);
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, KeyEvent.META_DOWN_MASK | KeyEvent.SHIFT_DOWN_MASK), DefaultEditorKit.selectionEndLineAction);
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, KeyEvent.ALT_DOWN_MASK | KeyEvent.SHIFT_DOWN_MASK), DefaultEditorKit.selectionPreviousWordAction);
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, KeyEvent.ALT_DOWN_MASK | KeyEvent.SHIFT_DOWN_MASK), DefaultEditorKit.selectionNextWordAction);

        // Other actions
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_A, KeyEvent.META_DOWN_MASK), DefaultEditorKit.selectAllAction);
    }
    
    /**
     * Executes a process with the given commandText, with some parameters
     * replaced. The resulting command will be split into arguments by spaces,
     * although sections can be quoted to group them together. Escaped quotes
     * (\") are ignored.
     * 
     * If the commandText isn't a valid CustomCommand, nothing will be executed.
     * 
     * @param commandText A command in CustomCommand format
     * @param title The title of the notification
     * @param message The message of the notification
     * @param channel The associated channel (may be null)
     * @return A result message intended for output to the user while testing
     */
    public static String showCommandNotification(String commandText, String title,
            String message, String channel) {
        CustomCommand command = CustomCommand.parse(commandText);

        Parameters param = Parameters.create("");
        param.put("title", title.replace("\"", "\\\""));
        param.put("message", message.replace("\"", "\\\""));
        param.put("channel", channel);
        param.put("chan", channel);
        
        if (command.hasError()) {
            LOGGER.warning("Notification command error: "+command.getSingleLineError());
            return "Error: "+command.getSingleLineError();
        } else {
            String resultCommand = command.replace(param);
            ProcessManager.execute(resultCommand, "Notification", null);
            return "Running: "+resultCommand;
        }
    }
    
    /**
     * Java 8u161/162 introduced a bug that causes high CPU usage when a
     * JTextField/JTextArea is focused as first component after the window is
     * focused.
     * 
     * This workaround aims to prevent this by rejecting that focus change if it
     * occurs and focusing another component first, then focusing the original
     * text component.
     * 
     * This may or may not actually work, but it seemed fine in testing.
     */
    public static void installTextComponentFocusWorkaround() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addVetoableChangeListener(new VetoableChangeListener() {

            private boolean rejectNext = false;
            private JComponent target;

            @Override
            public void vetoableChange(PropertyChangeEvent evt) throws PropertyVetoException {
                if (evt.getNewValue() != null) {
                    if (rejectNext && evt.getPropertyName().equals("focusOwner")) {
                        if (evt.getNewValue() instanceof JTextComponent component) {
                            // Move focus up, this usually moves it to the
                            // window itself
                            KeyboardFocusManager.getCurrentKeyboardFocusManager().upFocusCycle(component);
                            target = component;
                            LOGGER.info("[Focus] Rejected JTextComponent focus");
                            // Reject focus change as well, otherwise this
                            // didn't seem to work
                            throw new PropertyVetoException("Rejected JTextComponent focus", evt);
                        } else {
                            // If anything else was focused, no need to reject
                            // anymore, change focus back if necessary
                            rejectNext = false;
                            if (target != null) {
                                LOGGER.info("[Focus] Temp: " + evt.getNewValue());
                                target.requestFocus();
                                target = null;
                            }
                        }
                    } else if (evt.getPropertyName().equals("focusedWindow")) {
                        // Next focus on a text component should be rejected
                        LOGGER.info("[Focus] Window focused");
                        rejectNext = true;
                    }
                }

                // Debug
                String oldV = evt.getOldValue() != null ? evt.getOldValue().getClass().toString() : null;
                String newV = evt.getNewValue() != null ? evt.getNewValue().getClass().toString() : null;
                //System.out.println(evt.getPropertyName()+": "+oldV+" -> "+newV);
            }
        });
    }
    
    /**
     * Logs window and component focus changes, plus mouse presses on a chat
     * input box together with the focus state at that moment, to the debug log
     * with a "[Focus]" prefix.
     */
    public static void installFocusLogging() {
        KeyboardFocusManager kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        for (String property : new String[]{"focusedWindow", "activeWindow", "focusOwner"}) {
            kfm.addPropertyChangeListener(property, e -> {
                LOGGER.log(Level.INFO, "[Focus] {0}: {1} -> {2}", new Object[]{
                    property, describeForFocusLog(e.getOldValue()), describeForFocusLog(e.getNewValue())});
            });
        }
        // The reported symptom is clicking the input box without getting a
        // caret, so record the focus state on each such click and again after
        // the click's focus request had time to complete. AWTEventListeners
        // run before the component handles the press, so the first line is
        // always the state from before the click.
        Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
            if (e.getID() == MouseEvent.MOUSE_PRESSED
                    && e.getSource() instanceof chatty.gui.components.ChannelEditBox input) {
                logInputFocusState("Input clicked", input, kfm);
                Timer timer = new Timer(250, t -> logInputFocusState("Input after click", input, kfm));
                timer.setRepeats(false);
                timer.start();
            }
        }, AWTEvent.MOUSE_EVENT_MASK);
    }

    private static void logInputFocusState(String label, JTextComponent input, KeyboardFocusManager kfm) {
        Window window = SwingUtilities.getWindowAncestor(input);
        LOGGER.log(Level.INFO, "[Focus] {0} in {1} (windowFocused={2}, active={3}, inputFocused={4}, caretVisible={5}, editable={6}, enabled={7}), focusedWindow={8}, focusOwner={9}", new Object[]{
            label,
            describeForFocusLog(window),
            window != null && window.isFocused(),
            window != null && window.isActive(),
            input.isFocusOwner(),
            input.getCaret() != null && input.getCaret().isVisible(),
            input.isEditable(),
            input.isEnabled(),
            describeForFocusLog(kfm.getFocusedWindow()),
            describeForFocusLog(kfm.getFocusOwner())});
    }

    private static String describeForFocusLog(Object o) {
        if (o == null) {
            return "none";
        }
        String type = o.getClass().getName();
        // Window names, not titles: titles can include stream titles with
        // emoji, the suspected trigger of the EDT stalls described in
        // DebugWindow.printLine
        if (o instanceof Frame || o instanceof Dialog) {
            return type + "(" + ((Window) o).getName() + ")";
        }
        if (o instanceof Window w) {
            return type + "(owner=" + describeForFocusLog(w.getOwner()) + ")";
        }
        if (o instanceof Component c) {
            Window w = SwingUtilities.getWindowAncestor(c);
            return type + (w != null ? " in " + describeForFocusLog(w) : "");
        }
        return type;
    }

    /**
     * On macOS, gives a window its keyboard focus back when it was clicked but
     * Java still has no focused window shortly afterwards. Does nothing on
     * other systems. Each recovery is written to the debug log with a
     * "[Focus]" prefix.
     */
    public static void installMacFocusRecovery() {
        if (!MiscUtil.OS_MAC) {
            return;
        }
        KeyboardFocusManager kfm = KeyboardFocusManager.getCurrentKeyboardFocusManager();
        Component[] clicked = new Component[1];
        // Clicking an inactive window also starts out without a focused window,
        // so give the regular focus event time to arrive first
        Timer check = new Timer(FOCUS_RECOVERY_DELAY_MS, e -> recoverWindowFocus(clicked[0], kfm));
        check.setRepeats(false);
        Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
            if (kfm.getFocusedWindow() == null
                    && e instanceof MouseEvent press && isFocusingPress(press)) {
                clicked[0] = press.getComponent();
                check.restart();
            }
        }, AWTEvent.MOUSE_EVENT_MASK);
        // Once any window got focus there is nothing to recover. If it is lost
        // again before the check, the user likely switched apps and must not be
        // pulled back.
        kfm.addPropertyChangeListener("focusedWindow", e -> {
            if (e.getNewValue() != null) {
                check.stop();
            }
        });
    }

    /**
     * Whether this is a mouse press that should give its window focus. Cmd and
     * Ctrl are excluded because macOS lets a Cmd+click act on a background
     * window without activating it, and Ctrl+click is a right-click.
     */
    static boolean isFocusingPress(MouseEvent e) {
        return e.getID() == MouseEvent.MOUSE_PRESSED
                && e.getButton() == MouseEvent.BUTTON1
                && !e.isMetaDown()
                && !e.isControlDown();
    }

    /**
     * Gives the window of the clicked component focus, and the component
     * itself if it is a text component. Does nothing if a window is focused
     * already or the clicked window can't have focus.
     */
    private static void recoverWindowFocus(Component clicked, KeyboardFocusManager kfm) {
        Window window = clicked instanceof Window w ? w : SwingUtilities.getWindowAncestor(clicked);
        if (kfm.getFocusedWindow() != null
                || window == null || !window.isShowing() || !window.isFocusableWindow()) {
            return;
        }
        // Java can miss that macOS gave a window focus (JDK-8311544). When that
        // was simulated, toFront() and requestFocus() on the window had no
        // effect, but moving focus to another window and back did.
        LOGGER.log(Level.INFO, "[Focus] Recovering focus for {0}", describeForFocusLog(window));
        JDialog helper = new JDialog(window);
        helper.setUndecorated(true);
        helper.setBounds(window.getX() + 5, window.getY() + 5, 1, 1);
        helper.setVisible(true);
        Timer close = new Timer(FOCUS_RECOVERY_HELPER_MS, e -> {
            helper.dispose();
            if (clicked instanceof JTextComponent) {
                clicked.requestFocusInWindow();
            }
        });
        close.setRepeats(false);
        close.start();
        Timer result = new Timer(FOCUS_RECOVERY_HELPER_MS + FOCUS_RECOVERY_DELAY_MS, e -> {
            LOGGER.log(Level.INFO, "[Focus] After recovery: focusedWindow={0}, focusOwner={1}, clickedFocused={2}", new Object[]{
                describeForFocusLog(kfm.getFocusedWindow()),
                describeForFocusLog(kfm.getFocusOwner()),
                clicked.isFocusOwner()});
        });
        result.setRepeats(false);
        result.start();
    }

    public static void resetFocusTraversalKeys(Component comp) {
        comp.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
        comp.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null);
    }
    
    public static void focusTest() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addVetoableChangeListener(evt -> {
            if (evt.getOldValue() != null) {
                System.out.println("from: "+evt.getOldValue().getClass().getName()+" ("+evt.getPropertyName()+")");
            }
            if (evt.getNewValue() != null) {
                System.out.println("to: "+evt.getNewValue().getClass().getName()+" ("+evt.getPropertyName()+")");
            }
            if (evt.getNewValue() instanceof ChannelTextPane) {
                //System.out.println("prevent");
                //throw new PropertyVetoException("abc", evt);
            }
        });
    }
    
    public static boolean inputLimitsEnabled;
    
    /**
     * Set a DocumentFilter that limits the text length and allows or filters
     * linebreak characters.
     * 
     * Note that this replaces an already set DocumentFilter.
     * 
     * @param comp The JTextComponent, using AbstractDocument
     * @param defaultLimit The character limit (a limit <= 0 means no limit)
     * @param allowNewlines false to filter linebreak characters
     * @param limitArray Optional additional limits, that overwrite the default
     * limit, can be specified as key/value pairs. The key (String) must be a
     * regex that if it matches causes the value (Integer) to be used as limit.
     * When several additional limits are provided, the first one that matches
     * is used. For example, when the first letter in the text component is a
     * "/" use the limit 5000: {@code ...(comp, 500, false, "^/", 5000)}
     */
    public static void installLengthLimitDocumentFilter(JTextComponent comp, int defaultLimit, boolean allowNewlines, Object... limitArray) {
        List<Pair<Pattern, Integer>> limits = new ArrayList<>();
        for (int i = 0; i + 1 < limitArray.length; i += 2) {
            Object patternObject = limitArray[i];
            Object limitObject = limitArray[i+1];
            Pattern pattern = null;
            int limit = -1;
            if (patternObject instanceof String) {
                pattern = Pattern.compile((String) patternObject);
            }
            if (limitObject instanceof Integer) {
                limit = (Integer) limitObject;
            }
            limits.add(new Pair<>(pattern, limit));
        }
        
        DocumentFilter filter = new DocumentFilter() {
            
            private final SimplePopup popup = new SimplePopup(comp, null);
            
            @Override
            public void replace(DocumentFilter.FilterBypass fb, int offset,
                    int delLength, String text, AttributeSet attrs) throws BadLocationException {
                String fullText = fb.getDocument().getText(0, offset)
                        + text
                        + fb.getDocument().getText(offset + delLength, fb.getDocument().getLength() - offset - delLength);
                
                int limit = defaultLimit;
                
                /**
                 * If component isn't showing or is not focus owner it's likely
                 * that the text was set automatically, not entered by the user.
                 */
                if (!inputLimitsEnabled || !comp.isShowing() || !comp.isFocusOwner()) {
                    limit = 0;
                }
                else {
                    for (Pair<Pattern, Integer> limitEntry : limits) {
                        if (limitEntry.key() != null
                                && limitEntry.key().matcher(fullText).find()) {
                            limit = limitEntry.value();
                            break;
                        }
                    }
                }

                if (text != null && !text.isEmpty() && limit > 0) {
                    int currentLength = fb.getDocument().getLength();
                    int overLimit = (currentLength + text.length()) - limit - delLength;
                    if (overLimit > 0) {
                        /**
                         * Might be negative otherwise if limit already exceeded
                         * (e.g. if the filter wasn't always active).
                         */
                        int newLength = Math.max(text.length() - overLimit, 0);
                        text = text.substring(0, newLength);
                        if (overLimit == 1) {
                            popup.showPopup("Length limit reached");
                        } else {
                            popup.showPopup("Length limit reached (" + overLimit + " over limit)");
                        }
                    }
                }
                if (!allowNewlines) {
                    text = StringUtil.removeLinebreakCharacters(text);
                }
                super.replace(fb, offset, delLength, text, attrs);
            }
            
        };
        Document doc = comp.getDocument();
        if (doc instanceof AbstractDocument ad) {
            //            if (ad.getDocumentFilter() != null) {
//                System.out.println("Filter already installed "+comp);
//            }
            ad.setDocumentFilter(filter);
        } else {
            throw new IllegalArgumentException("Textcomponent not using AbstractDocument");
        }
    }
    
    public static JLabel createInputLenghtLabel(JTextComponent comp, int max) {
        JLabel label = new JLabel() {
            
            @Override
            public Dimension getPreferredSize() {
                int width = getFontMetrics(getFont()).stringWidth(max+"/"+max);
                Dimension d = super.getPreferredSize();
                return new Dimension(Math.max(d.width, width), d.height);
            }
            
        };
        label.setHorizontalAlignment(SwingConstants.CENTER);
        Runnable action = () -> label.setText(String.format("%d/%d", comp.getText().length(), max));
        GuiUtil.addChangeListener(comp.getDocument(), e -> {
            // Set value after change
            action.run();
        });
        // Set initial value
        action.run();
        return label;
    }
    
    /**
     * Set the height of the target component to the height of the source
     * component, by using preferred size.
     * 
     * @param target The component to change the size on
     * @param source The component to retrieve the height from
     */
    public static void matchHeight(JComponent target, JComponent source) {
        target.setPreferredSize(
                new Dimension(
                        target.getPreferredSize().width,
                        source.getPreferredSize().height
                ));
    }
    
    public static ImageIcon getScaledIcon(Icon icon, int w, int h) {
        BufferedImage img = new BufferedImage(
                icon.getIconWidth(),
                icon.getIconHeight(),
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        icon.paintIcon(null, g, 0, 0);
        g.dispose();
        return new ImageIcon(img.getScaledInstance(w, h, Image.SCALE_SMOOTH));
    }
    
    /**
     * If the given icon is null, load icon with the given name instead.
     * 
     * @param icon The icon
     * @param c Load the fallback icon relative to this class
     * @param name The file name in the JAR
     * @return The given icon, or the fallback icon loaded from the JAR
     */
    public static Icon getFallbackIcon(Icon icon, Class c, String name) {
        if (icon == null) {
            return getIcon(c, name);
        }
        return icon;
    }
    
    public static ImageIcon getIcon(Object o, String name) {
        return getIcon(o.getClass(), name);
    }
    
    public static ImageIcon getIcon(Class c, String name) {
        return new ImageIcon(Toolkit.getDefaultToolkit().createImage(c.getResource(name)));
    }
    
    /**
     * Combine the two given icons horizontally into a new icon.
     * 
     * @param a The left icon in the resulting icon
     * @param b The right icon in the resulting icon
     * @param space Space between the icons in pixels
     * @return The new icon
     */
    public static ImageIcon combineIcons(ImageIcon a, ImageIcon b, int space) {
        int width = a.getIconWidth() + b.getIconWidth() + space;
        int height = Math.max(a.getIconHeight(), b.getIconHeight());
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.drawImage(a.getImage(), 0, 0, null);
        g.drawImage(b.getImage(), a.getIconWidth() + space, 0, null);
        g.dispose();
        return new ImageIcon(img);
    }
    
    public static ImageIcon createEmptyIcon(int width, int height) {
        BufferedImage res = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        return new ImageIcon(res);
    }
    
    public static ImageIcon substituteColor(ImageIcon icon, Color search, Color target) {
        BufferedImage img = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.drawImage(icon.getImage(), 0, 0, null);
        g.dispose();
        substituteColor(img, search, target);
        return new ImageIcon(img);
    }
    
    public static void substituteColor(BufferedImage img, Color search, Color target) {
        int RGB_MASK = 0x00ffffff;
        int ALPHA_MASK = 0xff000000;
        
        int searchRGB = search.getRed() << 16 | search.getGreen() << 8 | search.getBlue();
        int targetRGB = target.getRed() << 16 | target.getGreen() << 8 | target.getBlue();
        
        int[] rgb = img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
        for (int i=0; i<rgb.length; i++) {
            if ((rgb[i] & RGB_MASK) == searchRGB) {
                rgb[i] = (rgb[i] & ALPHA_MASK) | targetRGB;
            }
        }
        img.setRGB(0, 0, img.getWidth(), img.getHeight(), rgb, 0, img.getWidth());
    }
    
    private static final long EDT_AND_WAIT_TIMEOUT_SECONDS = 5;

    /**
     * Like {@link SwingUtilities#invokeAndWait(Runnable)}, but bounded: if
     * the EDT doesn't run the given code within a few seconds (e.g. because
     * it's blocked or already gone), this gives up and returns instead of
     * blocking the calling thread forever. Notably reached from the JVM
     * shutdown hook (Shutdown.java) on save, where hanging here would
     * prevent the app from ever fully exiting.
     *
     * @param runnable
     * @param description Used for the warning logged if this times out
     */
    public static void edtAndWait(Runnable runnable, String description) {
        if (SwingUtilities.isEventDispatchThread()) {
            runnable.run();
            return;
        }
        CountDownLatch done = new CountDownLatch(1);
        SwingUtilities.invokeLater(() -> {
            try {
                runnable.run();
            } finally {
                done.countDown();
            }
        });
        try {
            if (!done.await(EDT_AND_WAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                LOGGER.warning("Timed out waiting for EDT ("+description+")");
            }
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            LOGGER.warning("Interrupted waiting for EDT ("+description+"): "+ex);
        }
    }
    
    /**
     * Run in the EDT, either by running it directly if already in the EDT or
     * by using {@link SwingUtilities#invokeLater(Runnable)}.
     * 
     * @param runnable 
     */
    public static void edt(Runnable runnable) {
        if (SwingUtilities.isEventDispatchThread()) {
            runnable.run();
        }
        else {
            SwingUtilities.invokeLater(runnable);
        }
    }
    
    /**
     * Get notified of any text changes in the document.
     * 
     * @param doc
     * @param listener 
     */
    public static void addChangeListener(Document doc, Consumer<DocumentEvent> listener) {
        doc.addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                listener.accept(e);
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                listener.accept(e);
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                listener.accept(e);
            }
        });
    }
    
    public static void addSimpleMouseListener(JComponent component, SimpleMouseListener listener) {
        component.addMouseListener(new MouseAdapter() {

            boolean inside = false;

            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    listener.contextMenu(e);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (inside) {
                    listener.mouseClicked(e);
                }
                if (e.isPopupTrigger()) {
                    listener.contextMenu(e);
                }
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                inside = true;
            }

            @Override
            public void mouseExited(MouseEvent e) {
                inside = false;
            }
        });
    }
    
    public static abstract class SimpleMouseListener {

        public void mouseClicked(MouseEvent e) {
        }

        public void contextMenu(MouseEvent e) {
        }

    }
    
    public static int getTableColumnHeaderWidth(JTable table, int column) {
        TableColumn tableColumn = table.getColumnModel().getColumn(column);
        Object value = tableColumn.getHeaderValue();
        TableCellRenderer renderer = tableColumn.getHeaderRenderer();

        if (renderer == null) {
            renderer = table.getTableHeader().getDefaultRenderer();
        }

        Component c = renderer.getTableCellRendererComponent(table, value, false, false, -1, column);
        return c.getPreferredSize().width;
    }
    
    public static void packKeepCenter(Window window) {
        Dimension size = window.getSize();
        window.pack();
        Point location = window.getLocation();
        location.translate(
                (size.width - window.getWidth()) / 2,
                (size.height - window.getHeight()) / 2
        );
        window.setLocation(location);
    }
    
}
