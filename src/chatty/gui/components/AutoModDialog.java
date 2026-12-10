
package chatty.gui.components;

import chatty.Helper;
import chatty.TwitchClient;
import chatty.User;
import chatty.gui.DockedDialogHelper;
import chatty.gui.DockedDialogManager;
import chatty.gui.MainGui;
import chatty.gui.components.menus.AutoModContextMenu;
import chatty.util.DateTime;
import chatty.util.MiscUtil;
import chatty.util.StringUtil;
import chatty.util.api.TwitchApi;
import chatty.util.api.TwitchApi.AutoModAction;
import chatty.util.api.TwitchApi.AutoModActionResult;
import chatty.util.api.eventsub.payloads.ModActionPayload;
import chatty.util.api.eventsub.payloads.ModActionPayload.AutoModMessageUpdate;
import chatty.util.dnd.DockContent;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 *
 * @author tduva
 */
public class AutoModDialog extends JDialog {
    
    private static final int MESSAGE_LIMIT = 20;

    private final MainGui gui;
    private final TwitchApi api;
    private final TwitchClient client;
    
    private final DockedDialogHelper helper;
    
    private final JList<Item> list;
    private final DefaultListModel<Item> data;
    private final Map<String, List<Item>> cache = new HashMap<>();

    private String currentRoom = "";
    private String currentRoomLoaded = "";

    /**
     * Show the items of all channels instead of only the current one.
     */
    private boolean allChannels;
    
    public AutoModDialog(MainGui main, TwitchApi api, TwitchClient client,
                         DockedDialogManager dockedDialogs) {
        super(main);
        setTitle("AutoMod");
        
        this.gui = main;
        this.api = api;
        this.client = client;

        list = new JList<>() {

            /**
             * To prevent horizontal scrolling and allow for tracking of the
             * viewport width.
             *
             * @return
             */
            @Override
            public boolean getScrollableTracksViewportWidth() {
                return true;
            }

        };
        data = new DefaultListModel<>();
        list.setModel(data);
        allChannels = client.settings.getBoolean("autoModAllChannels");
        list.setCellRenderer(new MyCellRenderer(() -> allChannels));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS);
        scroll.getVerticalScrollBar().setUnitIncrement(20);
        add(scroll);
        
        DockContent content = dockedDialogs.createStyledContent(scroll, "AutoMod", "-automod-");
        helper = dockedDialogs.createHelper(new DockedDialogHelper.DockedDialog() {
            @Override
            public void setVisible(boolean visible) {
                AutoModDialog.super.setVisible(visible);
            }

            @Override
            public boolean isVisible() {
                return AutoModDialog.super.isVisible();
            }

            @Override
            public void addComponent(Component comp) {
                add(comp);
            }

            @Override
            public void removeComponent(Component comp) {
                remove(comp);
            }

            @Override
            public Window getWindow() {
                return AutoModDialog.this;
            }

            @Override
            public DockContent getContent() {
                return content;
            }
        });
        helper.setChannelChangeListener(channel -> {
            if (isVisible()) {
                setStream(Helper.toStream(channel));
            }
        });
        
        list.addMouseListener(new MouseAdapter() {

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    openUserInfoDialog();
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                openContextMenu(e);
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                openContextMenu(e);
            }
        });
        
        Timer timer = new Timer(30000, e -> list.repaint());
        timer.setRepeats(true);
        timer.start();
        
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("A"), "automod.approve");
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("alt A"), "automod.approve");
        list.getActionMap().put("automod.approve", new AbstractAction() {

            @Override
            public void actionPerformed(ActionEvent e) {
                approve(null);
            }
        });
        
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("D"), "automod.deny");
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("alt D"), "automod.deny");
        list.getActionMap().put("automod.deny", new AbstractAction() {

            @Override
            public void actionPerformed(ActionEvent e) {
                deny(null);
            }
        });
        
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("S"), "automod.next");
        list.getActionMap().put("automod.next", new AbstractAction() {

            @Override
            public void actionPerformed(ActionEvent e) {
                selectNext();
            }
        });
        
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("W"), "automod.previous");
        list.getActionMap().put("automod.previous", new AbstractAction() {

            @Override
            public void actionPerformed(ActionEvent e) {
                selectPrevious();
            }
        });
        
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("alt S"), "automod.nextUnhandled");
        list.getActionMap().put("automod.nextUnhandled", new AbstractAction() {

            @Override
            public void actionPerformed(ActionEvent e) {
                selectNext(true);
            }
        });
        
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("alt W"), "automod.previousUnhandled");
        list.getActionMap().put("automod.previousUnhandled", new AbstractAction() {

            @Override
            public void actionPerformed(ActionEvent e) {
                selectPrevious(true);
            }
        });
        
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("Q"), "automod.close");
        list.getActionMap().put("automod.close", new AbstractAction() {

            @Override
            public void actionPerformed(ActionEvent e) {
                setVisible(false);
            }
        });
        
        ComponentListener l = new ComponentAdapter() {

            @Override
            public void componentResized(ComponentEvent e) {
// Trick from kleopatra:
// https://stackoverflow.com/questions/7306295/swing-jlist-with-multiline-text-and-dynamic-height
                // next line possible if list is of type JXList
                // list.invalidateCellSizeCache();
                // for core: force cache invalidation by temporarily setting fixed height
                list.setFixedCellHeight(10);
                list.setFixedCellHeight(-1);
            }

        };
        list.addComponentListener(l);

        setSize(new Dimension(400, 200));
    }
    
    @Override
    public void setVisible(boolean visible) {
        helper.setVisible(visible, true);
    }

    @Override
    public boolean isVisible() {
        if (helper != null) {
            return helper.isVisible();
        }
        return super.isVisible();
    }
    
    @Override
    public void setTitle(String title) {
        super.setTitle(title);
        if (helper != null) {
            helper.getContent().setLongTitle(title);
        }
    }
    
    public void showDialog() {
        switchDataToCurrent();
        setVisible(true);
        list.setSelectedIndex(data.size() - 1);
        scrollDown();
    }
    
    public void setStream(String stream) {
        if (stream != null && !stream.equals(currentRoom)) {
            currentRoom = stream;
            helper.setCurrentChannel(stream);
            if (isVisible()) {
                switchDataToCurrent();
            }
        }
    }
    
    private void switchDataToCurrent() {
        // In all-channels mode the list doesn't depend on the current room
        String toLoad = allChannels ? ALL_CHANNELS_KEY : currentRoom;
        if (!toLoad.equals(currentRoomLoaded)) {
            currentRoomLoaded = toLoad;

            String label = allChannels ? "all channels" : currentRoom;
            setTitle("AutoMod (" + label + ") [Use Context Menu to Approve/Deny]");

            List<Item> items = allChannels ? mergeByArrival(cache.values()) : cache.get(currentRoom);
            data.removeAllElements();
            if (items != null) {
                for (Item item : items) {
                    data.addElement(item);
                }
            }
            scrollDown();
        }
    }

    /**
     * Not a valid stream name, so it can't collide with a room.
     */
    private static final String ALL_CHANNELS_KEY = "#all";

    private void setAllChannels(boolean enabled) {
        allChannels = enabled;
        client.settings.setBoolean("autoModAllChannels", enabled);
        switchDataToCurrent();
        list.repaint();
    }

    /**
     * @param rooms The items of each room, each in arrival order
     * @return All items in arrival order
     */
    static List<Item> mergeByArrival(Collection<List<Item>> rooms) {
        List<Item> result = new ArrayList<>();
        for (List<Item> room : rooms) {
            result.addAll(room);
        }
        result.sort(Comparator.comparingLong(item -> item.arrivalSeq));
        return result;
    }

    /**
     * @param room The items of one room, oldest first
     * @param item The item to add at the end
     * @param limit The maximum number of items to keep
     * @return The oldest item, if it was removed to stay within the limit,
     * otherwise null
     */
    static Item addAndEvictOldest(List<Item> room, Item item, int limit) {
        room.add(item);
        if (room.size() > limit) {
            return room.removeFirst();
        }
        return null;
    }
    
    public void addData(ModActionPayload modData) {
        if (modData.stream == null) {
            return;
        }
        if (modData.type == ModActionPayload.Type.AUTOMOD_FILTERED) {
            addItem(modData);
        }
        if (modData.type == ModActionPayload.Type.AUTOMOD_APPROVED) {
            handledExternally(modData, Item.STATUS_APPROVED);
        }
        if (modData.type == ModActionPayload.Type.AUTOMOD_DENIED) {
            handledExternally(modData, Item.STATUS_DENIED);
        }
        if (modData.type == ModActionPayload.Type.AUTOMOD_EXPIRED) {
            handledExternally(modData, Item.STATUS_EXPIRED);
        }
    }

    /**
     * Result of an API request to approve/deny a message.
     * 
     * @param action
     * @param msgId
     * @param result
     */
    public void requestResult(TwitchApi.AutoModAction action, String msgId, TwitchApi.AutoModActionResult result) {
        Item changedItem = findItemByMsgId(msgId);
        if (changedItem != null) {
            changedItem.setRequestPending(false);
            if (result == AutoModActionResult.SUCCESS && action == AutoModAction.ALLOW) {
                changedItem.setStatus(Item.STATUS_APPROVED);
            }
            else if (result == AutoModActionResult.SUCCESS && action == AutoModAction.DENY) {
                changedItem.setStatus(Item.STATUS_DENIED);
            }
            else if (changedItem.status <= Item.STATUS_NONE) {
                if (result == AutoModActionResult.ALREADY_PROCESSED) {
                    changedItem.setStatus(Item.STATUS_HANDLED);
                }
                else if (result == AutoModActionResult.NOT_FOUND) {
                    changedItem.setStatus(Item.STATUS_NA);
                }
                else {
                    changedItem.setStatus(Item.STATUS_ERROR);
                }
            }
        }
        repaintFor(changedItem);
    }
    
    private Item findItemByMsgId(String msgId) {
        for (List<Item> items : cache.values()) {
            for (Item item : items) {
                if (getMsgId(item.data).equals(msgId)) {
                    return item;
                }
            }
        }
        return null;
    }
    
    private void addItem(ModActionPayload modData) {
        AutoModMessageUpdate eventData = (AutoModMessageUpdate) modData.action;
        if (StringUtil.isNullOrEmpty(eventData.getMsgId())) {
            return;
        }
        
        String room = modData.stream;
        String channel = Helper.toValidChannel(modData.stream);
        String username = eventData.getUsername();
        String message = eventData.getMessage();
        String reason = eventData.getReason();
        if (channel == null) {
            return;
        }
        if (!Helper.isValidStream(username)) {
            return;
        }
        
        User user = client.getUser(channel, username);
        user.addAutoModMessage(message, eventData.getMsgId(), reason, modData.type, null);
        gui.updateUserinfo(user);
        Item item = new Item(modData, user);

        if (!cache.containsKey(room)) {
            cache.put(room, new ArrayList<>());
        }
        Item removed = addAndEvictOldest(cache.get(room), item, MESSAGE_LIMIT);
        if (removed != null) {
            // Not necessarily the first row in all-channels mode
            data.removeElement(removed);
        }

        if (allChannels || room.equals(currentRoom)) {
            data.addElement(item);
            scrollDownIfApplicable();
            helper.setNewMessage();
        }
    }

    /**
     * Message has been handled by another user, so determine if corresponding
     * message can be found and set the status accordingly.
     * 
     * @param modData
     * @param status 
     */
    private void handledExternally(ModActionPayload modData, int status) {
        AutoModMessageUpdate update = (AutoModMessageUpdate) modData.action;
        // Twitch expires holds on its own, any moderator field is meaningless
        String handledBy = status == Item.STATUS_EXPIRED ? null : modData.created_by;
        String targetUsername = update.getUsername();
        String room = modData.stream;
        String msgId = update.getMsgId();
        Item item;
        if (!StringUtil.isNullOrEmpty(msgId)) {
            item = findItemByMsgId(msgId);
        } else {
            item = findItemByUsername(room, targetUsername);
        }
        if (item != null && !item.hasRequestPending && !item.isHandled()) {
            item.setStatus(status, handledBy);
            repaintFor(item);
        }
        
        String channel = Helper.toValidChannel(modData.stream);
        if (channel != null) {
            User user = client.getUser(channel, targetUsername);
            user.addAutoModMessage(update.getMessage(), update.getMsgId(), update.getReason(), modData.type, handledBy);
            gui.updateUserinfo(user);
        }
    }
    
    /**
     * Find a single Item by username for a given room. The issue with this is
     * that Twitch only provides the username for approved messages (and a new
     * message id), so only return an Item if only one for that username was
     * found in the last 5 minutes that hasn't been handled yet. Messages seem
     * to get removed after a few minutes, so messages older than 5 minutes
     * probably can't be approved anymore. Still, this isn't that pretty.
     * 
     * @param room
     * @param username
     * @return 
     */
    private Item findItemByUsername(String room, String username) {
        Item foundItem = null;
        List<Item> items = cache.get(room);
        if (items != null) {
            boolean oldEnoughHistory = false;
            for (int i=items.size() - 1; i>=0; i--) {
                Item item = items.get(i);
                if (item.getAge() > 5*60) {
                    oldEnoughHistory = true;
                    break;
                }
                if (!item.hasRequestPending && !item.isHandled()
                        && item.targetUser.getName().equals(username)) {
                    if (foundItem != null) {
                        // Can't be more than one Item, since we don't know
                        // which is the correct one by just the username
                        foundItem = null;
                        break;
                    }
                    foundItem = item;
                }
            }
            if (!oldEnoughHistory) {
                foundItem = null;
            }
        }
        return foundItem;
    }
    
    private void scrollDownIfApplicable() {
        if (list.getLastVisibleIndex() >= data.size() - 2) {
            scrollDown();
        }
    }
    
    private void scrollDown() {
        list.ensureIndexIsVisible(data.size() - 1);
        SwingUtilities.invokeLater(() -> list.ensureIndexIsVisible(data.size() - 1));
    }

    /**
     * Select the list item at the location of this MouseEvent, if any.
     * 
     * @param e The MouseEvent
     */
    private void selectClicked(MouseEvent e) {
        int index = list.locationToIndex(e.getPoint());
        if (index != -1) {
            list.setSelectedIndex(index);
        }
    }
    
    private void openContextMenu(MouseEvent e) {
        if (e.isPopupTrigger()) {
            selectClicked(e);
            Item selectedItem = list.getSelectedValue();
            AutoModContextMenu m = new AutoModContextMenu(selectedItem, helper, allChannels, (item, e1) -> {
                switch (e1.getActionCommand()) {
                    case "allChannels" -> setAllChannels(!allChannels);
                    case "approve" -> approve(item);
                    case "reject" -> deny(item);
                    case "copy" -> MiscUtil.copyToClipboard(item.toString());
                    case "help" -> gui.openHelp(null, "automod");
                    case "user" -> openUserInfoDialog();
                    case "close" -> setVisible(false);
                }
                helper.menuAction(e1);
            });
            m.show(list, e.getX(), e.getY());
        }
    }
    
    private String getMsgId(ModActionPayload data) {
        if (data.action instanceof AutoModMessageUpdate) {
            return ((AutoModMessageUpdate) data.action).getMsgId();
        }
        return null;
    }
    
    private void openUserInfoDialog() {
        Item item = list.getSelectedValue();
        if (item != null) {
            gui.openUserInfoDialog(item.targetUser, null, getMsgId(item.data));
        }
    }
    
    private void approve(Item item) {
        if (item == null) {
            item = list.getSelectedValue();
        }
        if (item == null) {
            return;
        }
        setPending(item);
        api.autoModApprove(getMsgId(item.data));
    }
    
    private void deny(Item item) {
        if (item == null) {
            item = list.getSelectedValue();
        }
        if (item == null) {
            return;
        }
        setPending(item);
        api.autoModDeny(getMsgId(item.data));
    }
    
    private void setPending(Item item) {
        item.setRequestPending(true);
        repaintFor(item);
    }
    
    private void repaintFor(Item item) {
        if (data.contains(item)) {
            list.repaint();
        }
    }
    
    /**
     * Selects the next entry in the list, relative to the current selection.
     */
    private void selectNext() {
        selectNext(false);
    }
    
    /**
     * Selects the previous entry in the list, relative to the current
     * selection.
     */
    private void selectPrevious() {
        selectPrevious(false);
    }
    
    /**
     * Selects the next entry in the list, relative to what is currently
     * selected.
     *
     * @param onlyUnhandled If true will only select an Item has a status of not
     * having been handled in any way yet
     */
    private void selectNext(boolean onlyUnhandled) {
        if (data.isEmpty()) {
            return;
        }
        int selected = list.getSelectedIndex();
        if (selected  == -1) {
            selected = data.size() - 2;
        }
        for (int i=selected+1;i < data.size();i++) {
            if (select(i, onlyUnhandled)) {
                return;
            }
        }
        /**
         * Tried, but could not select anything new, but also not currently at
         * the last item. This can happen with Alt+S when last item is already
         * handled to indicate there are no more items, but still scroll down
         * for items that may be added later.
         */
        if (list.getSelectedIndex() != data.size() - 1) {
            scrollDown();
            list.removeSelectionInterval(selected, selected);
        }
    }
    
    /**
     * Selects the previous entry in the list, relative to what is currently
     * selected.
     *
     * @param onlyUnhandled If true will only select an Item has a status of not
     * having been handled in any way yet
     */
    private void selectPrevious(boolean onlyUnhandled) {
        if (data.isEmpty()) {
            return;
        }
        int selected = list.getSelectedIndex();
        if (selected == -1) {
            selected = data.size();
        }
        for (int i=selected-1;i >= 0;i--) {
            if (select(i, onlyUnhandled)) {
                return;
            }
        }
    }
    
    /**
     * Select the given index of the list.
     * 
     * @param i The index to select
     * @param onlyUnhandled If true will only select this index if this Item is
     * not handled yet in any way
     * @return true if this index was selected, false otherwise
     */
    private boolean select(int i, boolean onlyUnhandled) {
        Item item = data.get(i);
        if (!onlyUnhandled || item.status == Item.STATUS_NONE) {
            list.setSelectedIndex(i);
            list.ensureIndexIsVisible(i);
            return true;
        }
        return false;
    }
    
    public static class Item {
        
        public static final int STATUS_NONE = 0;
        public static final int STATUS_HANDLED = 2;
        public static final int STATUS_ERROR = 3;
        public static final int STATUS_NA = 4;
        public static final int STATUS_APPROVED = 5;
        public static final int STATUS_DENIED = 6;
        public static final int STATUS_EXPIRED = 7;
        
        private static final AtomicLong NEXT_ARRIVAL_SEQ = new AtomicLong();

        public final ModActionPayload data;
        public final User targetUser;
        /**
         * Arrival order across all channels.
         */
        final long arrivalSeq = NEXT_ARRIVAL_SEQ.getAndIncrement();
        private int status;
        private String handledBy;
        private boolean hasRequestPending;
        
        Item(ModActionPayload data, User targetUser) {
            this.data = data;
            this.targetUser = targetUser;
        }
        
        public void setStatus(int status, String handledBy) {
            this.status = status;
            this.handledBy = handledBy;
        }
        
        public void setStatus(int status) {
            setStatus(status, null);
        }
        
        public void setRequestPending(boolean isPending) {
            this.hasRequestPending = isPending;
        }
        
        public boolean hasRequestPending() {
            return hasRequestPending;
        }
        
        public String getHandledBy() {
            return handledBy;
        }
        
        public boolean isHandled() {
            return status == STATUS_APPROVED || status == STATUS_DENIED || status == STATUS_HANDLED || status == STATUS_NA
                    || status == STATUS_EXPIRED;
        }
        
        /**
         * Returns the age of this item in seconds.
         * 
         * @return 
         */
        public long getAge() {
            return (System.currentTimeMillis() - data.created_at) / 1000;
        }
        
        @Override
        public String toString() {
            AutoModMessageUpdate update = (AutoModMessageUpdate) data.action;
            return String.format("[%s] <%s> %s",
                    DateTime.format(data.created_at),
                    update.getUsername(),
                    update.getMessage());
        }
        
        public String getStatusText() {
            if (hasRequestPending) {
                return "Pending";
            }
            return switch (status) {
                case STATUS_HANDLED -> "Handled";
                case STATUS_APPROVED -> "Approved";
                case STATUS_DENIED -> "Denied";
                case STATUS_ERROR -> "Error";
                case STATUS_NA -> "N/A";
                case STATUS_EXPIRED -> "Expired";
                default -> "";
            };
        }
        
    }
    
   /**
     * Custom renderer to use a text area and borders etc.
     */
    private static class MyCellRenderer extends DefaultListCellRenderer {

        private final JTextArea area;
        private final BooleanSupplier showChannel;

        public MyCellRenderer(BooleanSupplier showChannel) {
            this.showChannel = showChannel;
            area = new JTextArea();
            area.setBorder(BorderFactory.createEmptyBorder(4, 5, 5, 5));
            area.setLineWrap(true);
            area.setWrapStyleWord(true);
        }
        
        @Override
        public Component getListCellRendererComponent(JList list, Object value,
                int index, boolean isSelected, boolean cellHasFocus) {
            if (value == null) {
                area.setText(null);
                return area;
            }
            //System.out.println("Getting rubberstamp for "+value);
            Item item = (Item)value;
            AutoModMessageUpdate updateData = (AutoModMessageUpdate) item.data.action;
            
            // Make Text
            String agoText;
            if (System.currentTimeMillis() - item.data.created_at < 60*1000) {
                agoText = "now";
            } else {
                agoText = DateTime.agoSingleCompact(item.data.created_at);
            }
            String status;
            if (item.hasRequestPending()) {
                status = "-Pending- ";
            } else if (item.getHandledBy() == null) {
                status = item.status > Item.STATUS_NONE ? "-"+item.getStatusText()+"- " : "";
            } else {
                status = item.status > Item.STATUS_NONE ? "-"+item.getStatusText()+" by "+item.getHandledBy()+"- " : "";
            }
            String text = String.format("%s%s[%s] <%s> %s",
                    showChannel.getAsBoolean() ? "#" + item.data.stream + " " : "",
                    status,
                    agoText,
                    updateData.getUsername(),
                    updateData.getMessage());
            area.setText(text);
            
            // Adjust size
            int width = list.getWidth();
            if (width > 0) {
                area.setSize(width, Short.MAX_VALUE);
            }

            // Selected Color
            if (isSelected) {
                area.setBackground(list.getSelectionBackground());
            } else {
                area.setBackground(list.getBackground());
            }
            if (item.isHandled() || item.getAge() > 60 * 5) {
                area.setForeground(Color.GRAY);
            } else {
                area.setForeground(list.getForeground());
            }
            return area;
        }
    }
    
}
