
package chatty.gui.components;

import chatty.ChannelState;
import chatty.Room;
import chatty.User;
import chatty.gui.Channels.DockChannelContainer;
import chatty.gui.*;
import chatty.gui.components.activity.ActivityEntry;
import chatty.gui.components.activity.ActivityIcon;
import chatty.gui.components.activity.ActivityLog;
import chatty.gui.components.activity.ActivityPanel;
import chatty.gui.components.activity.ScrollPositionKeeper;
import chatty.gui.components.menus.ContextMenuListener;
import chatty.gui.components.menus.TextSelectionMenu;
import chatty.gui.components.textpane.ChannelTextPane;
import chatty.gui.components.textpane.ChatTarget;
import chatty.gui.components.textpane.InfoMessage;
import chatty.gui.components.textpane.Message;
import chatty.util.ElapsedTime;
import chatty.util.MiscUtil;
import chatty.util.StringUtil;
import chatty.util.api.AccessChecker;
import chatty.util.api.PinnedMessage;
import chatty.util.api.TokenInfo;
import chatty.util.api.eventsub.payloads.SuspiciousMessagePayload;
import chatty.util.colors.ColorCorrectionNew;
import chatty.util.commands.CustomCommand;
import chatty.util.commands.Parameters;
import chatty.util.modview.NextAd;
import chatty.util.api.eventsub.payloads.ModActionPayload;

import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * A single channel window, combining styled text pane, userlist and input box.
 * 
 * @author tduva
 */
public final class Channel extends JPanel {

    public enum Type {
        NONE, CHANNEL, WHISPER, SPECIAL
    }
    
    private static final int DIVIDER_SIZE = 5;
    
    private final JPanel inputPanel;
    private final ChannelEditBox input;
    private final ChannelTextPane text;
    private final UserList users;
    private final JSplitPane mainPane;
    private final JScrollPane userlist;
    private final JScrollPane west;
    private final StyleServer styleManager;
    private final MainGui main;
    private Type type;
    
    private final ChatCooldown cooldown = new ChatCooldown();
    private final JLabel cooldownLabel = new JLabel();
    private final JLabel nextAdLabel = new JLabel();
    private final JButton nextAdButton = new JButton();
    private final Timer cooldownTimer = new Timer(1000, e -> updateCooldown());
    
    private DockChannelContainer content;
    
    private boolean userlistEnabled = true;
    private int previousUserlistWidth;
    private int userlistMinWidth;

    private Room room;
    
    private ModerationPanel modPanel;
    private JDialog modPanelPopup;
    private final JButton modPanelButton;

    private final JButton pinButton;
    private ExtendedTextPane pinText;
    private JDialog pinPopup;
    private boolean canReadPinnedMessage;
    private PinnedMessage shownPinnedMessage;

    private final ActivityLog activityLog = new ActivityLog();
    private final ActivityPanel activityPanel;
    private final JButton activityButton;
    private boolean isActivityEnabled;
    private Set<ActivityEntry.Kind> hiddenActivity = EnumSet.noneOf(ActivityEntry.Kind.class);

    public Channel(final Room room, Type type, MainGui main, StyleManager styleManager,
            ContextMenuListener contextMenuListener, boolean insertTop) {
        this.setLayout(new BorderLayout());
        this.styleManager = styleManager;
        this.main = main;
        this.type = type;
        this.room = room;
        setName(room.getDisplayName());
        
        // Text Pane
        text = new ChannelTextPane(main, styleManager, ChannelTextPane.Type.REGULAR, true, insertTop);
        text.setContextMenuListener(contextMenuListener);
        
        setTextPreferredSizeTemporarily();
        
        west = new JScrollPane(text);
        ScrollPositionKeeper scrollPositionKeeper = new ScrollPositionKeeper(west, this::getActivityPanelHeight, insertTop);
        text.setScrollPane(west);
        scrollPositionKeeper.addRestoreListener();
        //System.out.println(west.getVerticalScrollBarPolicy());
        //System.out.println(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        west.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_ALWAYS);
        west.getVerticalScrollBar().setUnitIncrement(40);
        /**
         * Default JScrollPane wheel scrolling uses MouseWheelEvent.getWheelRotation(),
         * which is rounded to whole units. On macOS trackpads that reports 0 for most
         * events during a slow scroll (so nothing moves) and then jumps by several
         * units at once during a flick, making scrolling feel disconnected from the
         * actual trackpad motion. Scrolling based on getPreciseWheelRotation() instead
         * tracks the trackpad smoothly.
         */
        west.setWheelScrollingEnabled(false);
        west.addMouseWheelListener(e -> {
            JScrollBar bar = west.getVerticalScrollBar();
            if (e.getScrollType() == MouseWheelEvent.WHEEL_UNIT_SCROLL) {
                int amount = (int) Math.round(e.getPreciseWheelRotation() * bar.getUnitIncrement());
                bar.setValue(bar.getValue() + amount);
            } else {
                int direction = e.getWheelRotation() < 0 ? -1 : 1;
                bar.setValue(bar.getValue() + direction * bar.getBlockIncrement(direction));
            }
        });

        
        // User list
        users = new UserList(contextMenuListener, main.getUserListener(), main.getSettings());
        updateUserlistSettings();
        userlist = new JScrollPane(users);
        
        
        // Split Pane
        mainPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,west,userlist);
        mainPane.setResizeWeight(1);
        mainPane.setDividerSize(DIVIDER_SIZE);
        
        // Text input
        input = new ChannelEditBox();
        input.addActionListener(main.getActionListener());
        input.setCompletionServer(new ChannelCompletion(this, main, input, users));
        input.setCompletionEnabled(main.getSettings().getBoolean("completionEnabled"));
        installLimits(input);
        TextSelectionMenu.install(input);
        
        inputPanel = new JPanel(new BorderLayout());
        inputPanel.add(input, BorderLayout.CENTER);
        
        modPanelButton = new JButton();
        modPanelButton.setToolTipText("Channel Moderation Settings");
        modPanelButton.setVisible(false);
        modPanelButton.addActionListener(e -> openModPanel());

        pinButton = new JButton();
        pinButton.setToolTipText("Pinned Message");
        pinButton.setVisible(false);
        pinButton.addActionListener(e -> togglePinPopup());

        activityButton = new JButton();
        activityButton.setToolTipText("Activity");
        activityButton.setVisible(false);
        activityButton.setFocusable(false);
        activityButton.addActionListener(e -> toggleActivity());

        // BorderLayout so all buttons fill the input's height
        JPanel inputButtons = new JPanel(new BorderLayout());
        nextAdLabel.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 4));
        nextAdLabel.setVisible(false);
        nextAdButton.setVisible(false);
        nextAdButton.setFocusable(false);
        GuiUtil.smallButtonInsets(nextAdButton);
        nextAdButton.addActionListener(e -> main.getNextAdManager().openModView(getStreamName()));
        JPanel leftButtons = new JPanel(new BorderLayout());
        leftButtons.add(nextAdLabel, BorderLayout.WEST);
        leftButtons.add(nextAdButton, BorderLayout.CENTER);
        leftButtons.add(pinButton, BorderLayout.EAST);
        inputButtons.add(leftButtons, BorderLayout.WEST);
        JPanel rightButtons = new JPanel(new BorderLayout());
        rightButtons.add(activityButton, BorderLayout.WEST);
        rightButtons.add(modPanelButton, BorderLayout.EAST);
        inputButtons.add(rightButtons, BorderLayout.EAST);
        cooldownLabel.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 4));
        cooldownLabel.setToolTipText("Time until you can chat again");
        cooldownLabel.setVisible(false);
        inputButtons.add(cooldownLabel, BorderLayout.CENTER);
        inputPanel.add(inputButtons, BorderLayout.EAST);

        activityPanel = new ActivityPanel(activityLog, new ActivityListener(), () -> getHeight() / 2);
        activityPanel.setVisible(false);

        JPanel bottomPanel = new JPanel(new BorderLayout()) {

            /**
             * Not cached, because the maximum height of the activity panel
             * depends on the height of the channel.
             */
            @Override
            public Dimension getPreferredSize() {
                return getLayout().preferredLayoutSize(this);
            }

        };
        bottomPanel.add(activityPanel, BorderLayout.CENTER);
        bottomPanel.add(inputPanel, BorderLayout.SOUTH);

        // Add components
        add(mainPane, BorderLayout.CENTER);
        add(bottomPanel, BorderLayout.SOUTH);
    }

    private class ActivityListener implements ActivityPanel.Listener {

        @Override
        public boolean jumpRequested(ChatTarget target) {
            return text.scrollTo(target, "Activity");
        }

        @Override
        public void copyRequested(String text) {
            MiscUtil.copyToClipboard(text);
        }

        @Override
        public void nameClicked(String username) {
            main.openUserInfoDialog(room.getChannel(), username);
        }

        @Override
        public void hiddenKindsChanged(Set<ActivityEntry.Kind> hidden) {
            List<String> names = new ArrayList<>();
            hidden.forEach(kind -> names.add(kind.name()));
            main.getSettings().putList("activityFeedHidden", names);
            main.getSettings().setSettingChanged("activityFeedHidden");
        }

        @Override
        public void heightChanged(int height) {
            main.getSettings().setLong("activityFeedHeight", height);
        }

        @Override
        public void closed() {
            setActivityOpen(false);
        }

    }

    /**
     * Add an entry to the activity list (EDT only).
     *
     * @param entry The entry, nothing is added if null
     * @param isIgnored Whether the event is on the ignore list
     */
    public void addActivity(ActivityEntry entry, boolean isIgnored) {
        if (entry != null && activityLog.add(entry, isIgnored, activityPanel.isVisible())) {
            activityPanel.entriesChanged();
            updateActivityButton();
        }
    }

    /**
     * @param isEnabled Whether to show the activity button, an open panel is
     * closed if not
     * @param height The height of the activity panel in pixels
     * @param hidden The kinds of entries not to show
     */
    public void setActivitySettings(boolean isEnabled, int height, Set<ActivityEntry.Kind> hidden) {
        isActivityEnabled = isEnabled;
        hiddenActivity = hidden;
        activityPanel.setPanelHeight(height);
        activityPanel.setHiddenKinds(hidden);
        updateActivityButton();
    }

    private int getActivityPanelHeight() {
        return activityPanel.isVisible() ? activityPanel.getHeight() : 0;
    }

    private void toggleActivity() {
        setActivityOpen(!activityPanel.isVisible());
    }

    private void setActivityOpen(boolean isOpen) {
        activityLog.markRead();
        activityPanel.setVisible(isOpen);
        updateActivityButton();
        revalidate();
    }

    private void updateActivityButton() {
        boolean isAvailable = isActivityEnabled && type == Type.CHANNEL;
        activityButton.setVisible(isAvailable);
        if (!isAvailable) {
            activityPanel.setVisible(false);
            return;
        }
        int height = input.getFontMetrics(input.getFont()).getHeight();
        activityButton.setIcon(new ActivityIcon(height, getButtonIconColor(activityButton),
                activityLog.hasUnread(hiddenActivity)));
    }
    
    /**
     * The local user's message was accepted (EDT only).
     *
     * @param slowModeSeconds The slow mode wait for the local user, 0 if none
     */
    public void messageSentCooldown(int slowModeSeconds) {
        cooldown.messageSent(System.currentTimeMillis(), slowModeSeconds);
        updateCooldown();
    }
    
    /**
     * Start the timeout countdown (EDT only). A duration of 0 or less
     * (permanent ban) shows nothing.
     */
    public void startTimeoutCooldown(long seconds) {
        cooldown.timedOut(System.currentTimeMillis(), seconds);
        updateCooldown();
    }
    
    public void clearSlowModeCooldown() {
        cooldown.clearSlowModeCooldown();
        updateCooldown();
    }
    
    /**
     * Shows when the next ad starts or the button to open mod view (EDT only).
     */
    public void setNextAd(NextAd.Display display) {
        updateNextAd(nextAdLabel, nextAdLabel.getText(), display, NextAd.Kind.TIME, nextAdLabel::setText);
        updateNextAd(nextAdButton, nextAdButton.getText(), display, NextAd.Kind.OPEN_BUTTON, nextAdButton::setText);
    }
    
    private static void updateNextAd(JComponent component, String currentText, NextAd.Display display,
            NextAd.Kind kind, Consumer<String> setText) {
        boolean show = display.kind() == kind;
        // Runs every second, so only cause a new layout if something changed
        if (show && !display.text().equals(currentText)) {
            setText.accept(display.text());
        }
        if (show && !Objects.equals(display.tooltip(), component.getToolTipText())) {
            component.setToolTipText(display.tooltip());
        }
        if (show != component.isVisible()) {
            component.setVisible(show);
        }
    }
    
    private void updateCooldown() {
        String text = main.getSettings().getBoolean("inputCooldownCountdown")
                ? cooldown.getText(System.currentTimeMillis()) : "";
        cooldownLabel.setText(text);
        cooldownLabel.setVisible(!text.isEmpty());
        if (text.isEmpty()) {
            cooldownTimer.stop();
        }
        else if (!cooldownTimer.isRunning()) {
            cooldownTimer.start();
        }
    }
    
    public void updateModButton() {
        boolean hasAccess = AccessChecker.isModerator(room.getChannel(), TokenInfo.Scope.MANAGE_CHAT);
        modPanelButton.setVisible(hasAccess);
        
        if (hasAccess && modPanelButton.getIcon() == null) {
            int height = input.getFontMetrics(input.getFont()).getHeight();
            ImageIcon icon = new ImageIcon(ModerationPanel.class.getResource("sword.png"));
            icon = GuiUtil.substituteColor(icon, Color.WHITE, getButtonIconColor(modPanelButton));
            icon = GuiUtil.getScaledIcon(icon, height, height);
            modPanelButton.setIcon(icon);
        }

        boolean couldReadPinnedMessage = canReadPinnedMessage;
        canReadPinnedMessage = AccessChecker.isModerator(room.getChannel(), TokenInfo.Scope.MANAGE_MSGS);
        // A disconnect or part clears the pinned message from the channel
        // state, so a rejoin also needs a new request. The time check keeps
        // repeated user updates from sending more while one is pending.
        boolean hasNoPinnedMessageResult = main.getChannelState(room.getChannel()).pinnedMessage() == null;
        if (canReadPinnedMessage
                && (!couldReadPinnedMessage
                    || (hasNoPinnedMessageResult && refreshedPinnedMessage.secondsElapsed(10)))) {
            refreshPinnedMessage();
        }
        updatePinButton();
    }

    private static Color getButtonIconColor(JButton button) {
        Color foreground = button.getForeground();
        return ColorCorrectionNew.offset(foreground, ColorCorrectionNew.getLightness(foreground) < 180 ? 0.75f : 0.9f);
    }

    /**
     * Requests the current pinned message, if the local user can read it in
     * this channel. The result arrives as a channel state update.
     */
    public void refreshPinnedMessage() {
        // Hides a pin whose end time has passed without waiting for the response
        updatePinButton();
        if (canReadPinnedMessage) {
            main.anonCustomCommand(room, CustomCommand.parse("/refresh pinnedMessage"), Parameters.create(""));
            refreshedPinnedMessage.set();
        }
    }

    /**
     * Shows the pin button while there is an active pinned message that the
     * local user can read, otherwise hides it and closes the popup. An open
     * popup is updated with the current message.
     */
    public void updatePinButton() {
        PinnedMessage pinnedMessage = main.getChannelState(room.getChannel()).pinnedMessage();
        // A failed request (rate limit, server error) says nothing about the
        // pin itself, so keep showing the last one until it expires
        if (pinnedMessage != null && pinnedMessage.hasError() && shownPinnedMessage != null) {
            pinnedMessage = shownPinnedMessage;
        }
        boolean isPinned = canReadPinnedMessage
                && pinnedMessage != null
                && pinnedMessage.isActive(System.currentTimeMillis());
        shownPinnedMessage = isPinned ? pinnedMessage : null;
        pinButton.setVisible(isPinned);
        if (!isPinned) {
            closePinPopup();
            return;
        }
        if (pinButton.getIcon() == null) {
            int height = input.getFontMetrics(input.getFont()).getHeight();
            pinButton.setIcon(new PushpinIcon(height, getButtonIconColor(pinButton)));
        }
        if (pinText != null) {
            pinText.setText(ModerationPanel.makePinnedMessageText(pinnedMessage));
        }
    }

    private void togglePinPopup() {
        if (pinPopup != null) {
            closePinPopup();
            return;
        }
        closeModPanel();
        if (pinText == null) {
            pinText = new ExtendedTextPane();
            pinText.setEditable(false);
            pinText.setLinkListener(url -> UrlOpener.openUrlPrompt(main, url));

            FocusAdapter closeOnFocus = new FocusAdapter() {

                @Override
                public void focusGained(FocusEvent e) {
                    closePinPopup();
                }

            };
            text.addFocusListener(closeOnFocus);
            input.addFocusListener(closeOnFocus);
        }
        pinText.setText(ModerationPanel.makePinnedMessageText(shownPinnedMessage));
        JScrollPane scroll = new JScrollPane(pinText);
        scroll.setPreferredSize(new Dimension(300, 70));
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createRaisedSoftBevelBorder(),
                BorderFactory.createTitledBorder("Pinned Message")));
        panel.add(scroll, BorderLayout.CENTER);

        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(input));
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter() {

            @Override
            public void windowClosing(WindowEvent e) {
                closePinPopup();
            }

        });
        GuiUtil.installEscapeCloseOperation(dialog);
        dialog.add(panel, BorderLayout.CENTER);
        dialog.setUndecorated(true);
        dialog.pack();
        dialog.setLocation(getPopupLocation(dialog.getPreferredSize()));
        dialog.setVisible(true);
        pinPopup = dialog;
    }

    private void closePinPopup() {
        if (pinPopup != null) {
            pinPopup.dispose();
            pinPopup = null;
        }
    }

    /**
     * Places a popup of the given size just above the input box, with its
     * right edge lined up with the right edge of the buttons beside it.
     */
    private Point getPopupLocation(Dimension popupSize) {
        Point location = inputPanel.getLocationOnScreen();
        return new Point(location.x + inputPanel.getWidth() - popupSize.width,
                         location.y - popupSize.height);
    }

    public void updateModPanel() {
        if (modPanel != null) {
            ChannelState state = main.getChannelState(room.getChannel());
            modPanel.updateState(state);
        }
    }
    
    public void closeModPanel() {
        if (modPanelPopup != null) {
            modPanelPopup.dispose();
            modPanelPopup = null;
        }
    }
    
    private final ElapsedTime refreshedPinnedMessage = new ElapsedTime();
    
    private void openModPanel() {
        if (modPanelPopup != null) {
            closeModPanel();
            return;
        }
        if (modPanel == null) {
            modPanel = new ModerationPanel(main, main.getSettings());
            modPanel.setBorder(BorderFactory.createRaisedSoftBevelBorder());
            modPanel.addCommandListener(s -> main.anonCustomCommand(room, CustomCommand.parse(s), Parameters.create("")));
            
            text.addFocusListener(new FocusAdapter() {

                @Override
                public void focusGained(FocusEvent e) {
                    closeModPanel();
                }

            });

            input.addFocusListener(new FocusAdapter() {

                @Override
                public void focusGained(FocusEvent e) {
                    closeModPanel();
                }

            });
        }
        if (refreshedPinnedMessage.secondsElapsed(30)) {
            main.anonCustomCommand(room, CustomCommand.parse("/refresh pinnedMessage"), Parameters.create(""));
            refreshedPinnedMessage.set();
        }
        updateModPanel();
        closePinPopup();
        // Use this instead of Popup now so you can TAB through it and child dialogs are in front
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(input));
        GuiUtil.installEscapeCloseOperation(dialog);
        dialog.add(modPanel, BorderLayout.CENTER);
        dialog.setUndecorated(true);
        dialog.pack();
        Dimension panelSize = dialog.getPreferredSize();
        dialog.setLocation(getPopupLocation(panelSize));
        dialog.setVisible(true);
        modPanelPopup = dialog;
    }
    
    /**
     * Create temporary input box for the $input() function.
     * 
     * @return 
     */
    public ChannelEditBox createInputBox() {
        ChannelEditBox result = new ChannelEditBox();
        result.setCompletionServer(new ChannelCompletion(this, main, result, users));
        result.setCompletionEnabled(main.getSettings().getBoolean("completionEnabled"));
        installLimits(result);
        TextSelectionMenu.install(result);
        return result;
    }
    
    private static void installLimits(JTextComponent comp) {
        GuiUtil.installLengthLimitDocumentFilter(comp, 500, false,
                // Might not be all commands that can send messages, but should be fine
                "^/(say|me|msg|msgreply|msgreplythread) ", 504,
                "^/", 100*1000);
    }
    
    public DockChannelContainer getDockContent() {
        return content;
    }
    
    public void setDockContent(DockChannelContainer content) {
        this.content = content;
        updateContentData();
    }
    
    private void updateContentData() {
        if (content != null) {
            content.setTitle(getName());
        }
    }
    
    public void init() {
        text.setChannel(this);
        
        input.requestFocusInWindow();
        setStyles();
    }
    
    public boolean setRoom(Room room) {
        if (room != null && this.room != room) {
            boolean isDifferentChannel = !room.getChannel().equals(getChannel());
            this.room = room;
            if (isDifferentChannel) {
                activityLog.clear();
                activityPanel.entriesChanged();
            }
            updateActivityButton();
            refreshBufferSize();
            setName(room.getDisplayName());
            updateContentData();
            getDockContent().setId(room.getChannel());
            return true;
        }
        return false;
    }
    
    public Room getRoom() {
        return room;
    }
    
    public void cleanUp() {
        text.cleanUp();
        input.cleanUp();
        // A running Timer would keep the closed channel in memory
        cooldownTimer.stop();
        activityPanel.cleanUp();
    }
    
    public void setType(Type type) {
        this.type = type;
        updateActivityButton();
    }
    
    public Type getType() {
        return type;
    }
    
    public void setScrollbarAlways(boolean always) {
        west.setVerticalScrollBarPolicy(always ? 
                JScrollPane.VERTICAL_SCROLLBAR_ALWAYS : JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
    }
    
    public void setMouseClickedListener(MouseClickedListener listener) {
        text.setMouseClickedListener(listener);
    }
    
    public String getChannel() {
        return room.getChannel();
    }
    
    @Override
    public String getToolTipText() {
        if (room.getStreamId() != null) {
            return room.getChannel()+" ("+room.getStreamId()+")";
        }
        return room.getChannel();
    }
    
    public String getFilename() {
        return room.getFilename();
    }
    
    @Override
    public String getName() {
        return room != null ? room.getDisplayName() : null;
    }
    
    public String getOwnerChannel() {
        return room.getOwnerChannel();
    }
    
    /**
     * Gets the name of the stream (without leading #) if it is a stream channel
     * (and thus has a leading #) ;)
     * 
     * @return The stream name, may return null
     */
    public String getStreamName() {
        return room.getStream();
    }
    
    public void addUser(User user) {
        users.addUser(user);
    }
    
    public void removeUser(User user) {
        users.removeUser(user);
    }
    
    public void updateUser(User user) {
        users.updateUser(user);
    }
    
    public void resortUserlist() {
        users.resort();
    }
    
    public void clearUsers() {
        users.clearUsers();
    }
    
    public int getNumUsers() {
        return users.getNumUsers();
    }
    
    public void updateUserlistSettings() {
        users.setDisplayNamesMode(main.getSettings().getLong("displayNamesModeUserlist"));
    }

    public ChannelEditBox getInput() {
        return input;
    }
    
    public String getInputText() {
        return input.getText();
    }

    @Override
    public boolean requestFocusInWindow() {
        return input.requestFocusInWindow();
    }
    
    
    // Messages
    
    public boolean search(String searchText) {
        return text.search(searchText);
    }
    
    public void resetSearch() {
        text.resetSearch();
    }
    
    public void printLine(String line) {
        text.printLine(line);
    }
    
    public void printInfoMessage(InfoMessage message) {
        text.printInfoMessage(message);
    }
    
    /**
     * @see ChannelTextPane#setAutoModOutcome(ModActionPayload, boolean)
     */
    public void setAutoModOutcome(ModActionPayload data, boolean showActionBy) {
        text.setAutoModOutcome(data, showActionBy);
    }
    
    /**
     * @see ChannelTextPane#removeAutoModLinks(String)
     */
    public void removeAutoModLinks(String msgId) {
        text.removeAutoModLinks(msgId);
    }
    
    /**
     * @see ChannelTextPane#removeSnoozeLink(String)
     */
    public void removeSnoozeLink(String offerId) {
        text.removeSnoozeLink(offerId);
    }
    
    public void userBanned(User user, long duration, String reason, String id) {
        text.userBanned(user, duration, reason, id);
    }
    
    public void printCompact(String type, User user) {
        text.printCompact(type, user);
    }
    
    public void printMessage(Message message) {
        text.printMessage(message);
    }

    public void printLowTrustInfo(User user, SuspiciousMessagePayload data) {
        text.printLowTrustInfo(user, data);
    }
    
    // Style
    
    public void refreshStyles() {
        text.refreshStyles();
        setStyles();
    }
    
    private void setStyles() {
        input.setFont(styleManager.getFont("input"));
        input.setBackground(styleManager.getColor("inputBackground"));
        input.setCaretColor(styleManager.getColor("inputForeground"));
        input.setForeground(styleManager.getColor("inputForeground"));
        input.setHistoryRequireCtrlMultirow(main.getSettings().getBoolean("inputHistoryMultirowRequireCtrl"));
        users.setFont(styleManager.getFont("userlist"));
        users.setBackground(styleManager.getColor("background"));
        users.setForeground(styleManager.getColor("foreground"));
        activityPanel.setStyles(styleManager.getFont("userlist"),
                styleManager.getColor("foreground"), styleManager.getColor("background"));
        updateActivityButton();
        refreshBufferSize();
    }
    
    private void refreshBufferSize() {
        Long bufferSize = (Long)main.getSettings().mapGet("bufferSizes", StringUtil.toLowerCase(getChannel()));
        text.setBufferSize(bufferSize != null ? bufferSize.intValue() : -1);
    }
    
    public void clearChat() {
        text.clearAll();
    }
    
    /**
     * Insert text into the input box at the current caret position.
     * 
     * @param text
     * @param options 
     * @throws NullPointerException if the text is null
     */
    public void insertText(String text, String options) {
        if (options.contains("p")) {
            input.setCaretPosition(0);
        }
        else if (options.contains("a")) {
            input.setCaretPosition(input.getText().length());
        }
        input.insertAtCaret(text, options.contains("s"));
        if (options.contains("b")) {
            input.setCaretPosition(0);
        }
        if (options.contains("e")) {
            input.setCaretPosition(input.getText().length());
        }
    }
    
    public void scroll(String action) {
        scroll(west.getVerticalScrollBar(), action);
    }
    
    public static void scroll(JScrollBar scrollbar, String action) {
        int now = scrollbar.getValue();
        int height = scrollbar.getVisibleAmount();
        height = height - height / 10;
        int newValue = switch (action) {
            case "pageUp" -> now - height;
            case "pageDown" -> now + height;
            default -> 0;
        };
        scrollbar.setValue(newValue);
    }
    
    public void setUserlistWidth(int width, int minWidth) {
        userlist.setPreferredSize(new Dimension(width, 10));
        userlist.setMinimumSize(new Dimension(minWidth, 0));
        userlistMinWidth = minWidth;
    }
    
    /**
     * Setting the preferred size to 0, so the text pane doesn't influence the
     * size of the userlist. Setting it back later so it doesn't flicker when
     * being scrolled up (and possibly other issues). This is an ugly hack, but
     * I don't know enough about this to find a proper solution.
     */
    private void setTextPreferredSizeTemporarily() {
        text.setPreferredSize(new Dimension(0, 0));
        Timer t = new Timer(5000, e -> text.setPreferredSize(null));
        t.setRepeats(false);
        t.start();
    }
    
    /**
     * Return 0 size, so resizing in a split pane works.
     * 
     * @return 
     */
    @Override
    public Dimension getMinimumSize() {
        return new Dimension(0, 0);
    }
    
    /**
     * Toggle visibility for the text input box.
     */
    public void toggleInput() {
        inputPanel.setVisible(!inputPanel.isVisible());
        revalidate();
    }
    
    private boolean inputPreviouslyShown = true;
    
    public void hideInput() {
        inputPreviouslyShown = inputPanel.isVisible();
        inputPanel.setVisible(false);
        revalidate();
    }
    
    public void restoreInput() {
        inputPanel.setVisible(inputPreviouslyShown);
        revalidate();
    }
    
    /**
     * Enable or disable the userlist. As with setting the initial size, this
     * requires some hacky stuff to get the size back correctly.
     * 
     * @param enable 
     */
    public void setUserlistEnabled(boolean enable) {
        if (enable == userlistEnabled) {
            return;
        }
        if (enable) {
            userlist.setVisible(true);
            mainPane.setDividerSize(DIVIDER_SIZE);
            setUserlistWidth(previousUserlistWidth, userlistMinWidth);
            setTextPreferredSizeTemporarily();
            mainPane.setDividerLocation(-1);
        } else {
            previousUserlistWidth = userlist.getWidth();
            userlist.setVisible(false);
            mainPane.setDividerSize(0);
        }
        userlistEnabled = enable;
        revalidate();
    }
    
    public void setCompletionEnabled(boolean enabled) {
        input.setCompletionEnabled(enabled);
    }
    
    /**
     * Toggle the userlist.
     */
    public void toggleUserlist() {
        setUserlistEnabled(!userlistEnabled);
    }
    
    public void selectPreviousUser() {
        text.selectPreviousUser();
    }
    
    public void selectNextUser() {
        text.selectNextUser();
    }
    
    public void selectNextUserExitAtBottom() {
        text.selectNextUserExitAtBottom();
    }
    
    public void exitUserSelection() {
        text.exitUserSelection();
    }
    
    public void toggleUserSelection() {
        text.toggleUserSelection();
    }
    
    public User getSelectedUser() {
        return text.getSelectedUser();
    }

    public String getSelectedMsgId() {
        return text.getSelectedMsgId();
    }

    public boolean updateMsgIdForTempId(String tempMsgId, String newMsgId) {
        return text.updateMsgIdForTempId(tempMsgId, newMsgId);
    }

    public boolean hasMsgId(String msgId) {
        return text.hasMsgId(msgId);
    }

    public boolean hasLineId(long lineId) {
        return text.hasLineId(lineId);
    }
    
    public void scrollToLine(long lineId, String label) {
        text.scrollToLine(lineId, label);
    }
    
    @Override
    public String toString() {
        return String.format("%s '%s'", type, room);
    }
    
}
