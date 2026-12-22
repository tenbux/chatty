
package chatty;

import chatty.ChannelStateManager.ChannelStateListener;
import chatty.User.UserSettings;
import chatty.gui.emoji.EmojiUtil;
import chatty.lang.Language;
import chatty.util.BotNameManager;
import chatty.util.ChatUptimeTracker;
import chatty.util.DateTime;
import chatty.util.StringUtil;
import chatty.util.api.Emoticons;
import chatty.util.irc.MsgTags;
import chatty.util.irc.UsernoticeInfo;
import chatty.util.irc.UserTagsUtil;
import chatty.util.settings.Settings;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 *
 * @author tduva
 */
public class TwitchConnection {
    
    public enum JoinError {
        NOT_REGISTERED, ALREADY_JOINED, INVALID_NAME, ROOM
    }
    
    private static final Logger LOGGER = Logger.getLogger(TwitchConnection.class.getName());

    private final ConnectionListener listener;
    private final Settings settings;
    private final ChatUptimeTracker uptimeTracker = new ChatUptimeTracker(
            Chatty.getPath(Chatty.PathType.SETTINGS).resolve("chat-uptime.dat"));

    /**
     * Downtime detected on the most recent successful (re)connect, in ms, or
     * 0 if none/not worth reporting. Read by outage backfill to determine
     * the gap to request missed messages for.
     */
    private volatile long lastDowntimeDurationMs = 0;

    /**
     * Wall-clock time of the most recent successful (re)connect that had
     * downtime attached, i.e. the end of the gap described by
     * {@link #lastDowntimeDurationMs}.
     */
    private volatile long lastDowntimeGapEndMs = 0;

    /**
     * Incremented each time downtime is detected, so callers (one per open
     * channel) can tell whether they've already acted on the current
     * downtime or it's from an earlier reconnect.
     */
    private final AtomicLong downtimeGeneration = new AtomicLong(0);

    /**
     * Channels that should be joined after connecting.
     */
    private volatile String[] autojoin;
    
    /**
     * Channels that are open in the program (in tabs if it's more than one).
     */
    private final Set<String> openChannels = Collections.synchronizedSet(new HashSet<>());
    
    /**
     * Channels that are waiting for their JOIN to be sent. The join queue is
     * cleared on disconnect, so without this they would be lost on reconnect.
     */
    private final Set<String> pendingJoins = Collections.synchronizedSet(new HashSet<>());
    
    /**
     * Channels to join first on reconnect, called on the IRC thread.
     */
    private volatile Supplier<List<String>> joinPrioritySupplier;

    /**
     * How many times to try to reconnect
     */
    private long maxReconnectionAttempts = -1;
    
    /**
     * The time in seconds between reconnection attempts. The first entry is the
     * time for the first attempt, second entry for the second attempt and so
     * on. The last entry is used for all further attempts.
     */
    private final static int[] RECONNECTION_DELAY = new int[]{1, 5, 5, 10, 10, 60, 120};

    private volatile Timer reconnectionTimer;

    /**
     * The username to send to the server. This is stored to reconnect.
     */
    private volatile String username;

    /**
     * The actual password to send to the server. This can be a token as well as
     * a password. This is stored to reconnect.
     */
    private volatile String password;
    
    private volatile String server;

    private volatile String serverPorts = "6667";

    /**
     * Holds the UserManager instance, which manages all the user objects.
     */
    protected final UserManager users = new UserManager();
    
    private final RoomManager rooms;

    private final IrcConnection irc;

    private final TwitchCommands twitchCommands;
    private final SpamProtection spamProtection;
    private final ChannelStateManager channelStates = new ChannelStateManager();
    
    private final SentMessages sentMessages = new SentMessages();

    public TwitchConnection(final ConnectionListener listener, Settings settings,
            String label, RoomManager rooms) {
        irc = new IrcConnection(label);
        this.listener = listener;
        this.settings = settings;
        this.twitchCommands = new TwitchCommands(this);
        this.rooms = rooms;
        spamProtection = new SpamProtection();
        spamProtection.setLinesPerSeconds(settings.getString("spamProtection"));
        users.setCapitalizedNames(settings.getBoolean("capitalizedNames"));
        users.setSettings(settings);
        users.addListener(user -> {
            if (user.isOnline()) {
                listener.onUserUpdated(user);
            }
        });
    }
    
    private TimerTask getReconnectionTimerTask() {
        return new TimerTask() {

            @Override
            public void run() {
                reconnect();
            }
        };
    }
    
    public void simulate(String data) {
        irc.simulate(data);
    }
    
    public void debugConnection() {
        irc.debugConnection();
    }
    
    public void addChannelStateListener(ChannelStateListener listener) {
        channelStates.addListener(listener);
    }
    
    public ChannelState getChannelState(String channel) {
        return channelStates.getState(channel);
    }
    
    public void setUserSettings(UserSettings settings) {
        users.setUserSettings(settings);
    }

    public void setBotNameManager(BotNameManager m) {
        users.setBotNameManager(m);
    }
    
    public void setCustomNamesManager(CustomNames customNames) {
        users.setCustomNamesManager(customNames);
    }
    
    public void setMaxReconnectionAttempts(long num) {
        this.maxReconnectionAttempts = num;
    }
    
    public void setSpamProtection(String setting) {
        spamProtection.setLinesPerSeconds(setting);
    }
    
    public String getSpamProtectionInfo() {
        return spamProtection.toString();
    }
    
    public void updateRoom(Room room) {
        users.updateRoom(room);
    }

    public User getUser(String channel, String name) {
        return users.getUser(rooms.getRoom(channel), name);
    }
    
    public User getExistingUser(String channel, String name) {
        name = StringUtil.toLowerCase(name);
        return users.getUserIfExists(channel, name);
    }
    
    public int clearLines(String channel, boolean numberOfMessagesOnly) {
        return users.clearLines(channel, numberOfMessagesOnly);
    }
    
    /**
     * The username used for the last connection.
     * 
     * @return 
     */
    public String getUsername() {
        return username;
    }
    
    public boolean isUserlistLoaded(String channel) {
        return irc.isRegistered() && irc.userlistReceived.contains(channel);
    }

    /**
     * Downtime detected on the most recent successful (re)connect, in ms,
     * or 0 if none/not worth reporting.
     */
    public long getLastDowntimeDurationMs() {
        return lastDowntimeDurationMs;
    }

    /**
     * Wall-clock end of the gap described by {@link #getLastDowntimeDurationMs()}.
     */
    public long getLastDowntimeGapEndMs() {
        return lastDowntimeGapEndMs;
    }

    /**
     * Increments each time downtime is detected, so callers can tell
     * whether they've already acted on the current downtime.
     */
    public long getDowntimeGeneration() {
        return downtimeGeneration.get();
    }

    /**
     * Computes the initial notification text for a USERNOTICE (the
     * system-msg tag, overridden for announcements) and validates that
     * login and text are both present. Kept separate from {@link
     * #makeUsernoticeInfo} so the live IRC path can apply this guard
     * before creating/updating the User object, exactly as it did before
     * that logic was shared with outage backfill.
     *
     * @return null if there's nothing to notify about
     */
    public static String makeInitialUsernoticeText(MsgTags tags, String login) {
        String text = StringUtil.removeLinebreakCharacters(tags.get("system-msg"));
        if (tags.isValue("msg-id", "announcement") && !StringUtil.isNullOrEmpty(login)) {
            String displayName = tags.get("display-name", login);
            text = String.format("<%s> ", displayName);
        }
        if (StringUtil.isNullOrEmpty(login, text)) {
            return null;
        }
        return text;
    }

    /**
     * Derives the notification label and (further augmented) display text
     * for a USERNOTICE, independent of any live-connection side effects
     * (queuing the subscriber address book, dispatching to listeners).
     * Shared between the live IRC path and outage backfill so recovered
     * notifications are formatted identically to ones received live.
     *
     * Assumes {@code user} already reflects {@code tags} (i.e. called
     * after updating the user from tags), and {@code text} is the result
     * of {@link #makeInitialUsernoticeText}.
     */
    public static UsernoticeInfo makeUsernoticeInfo(User user, MsgTags tags, String text, String message) {
        String login = tags.get("login");
        int months = tags.getInteger("msg-param-cumulative-months", -1);
        if (months == -1) {
            months = tags.getInteger("msg-param-months", -1);
        }
        int giftMonths = tags.getInteger("msg-param-gift-months", -1);

        if (tags.isValueOf("msg-id", "resub", "sub", "subgift", "anonsubgift")) {
            text = text.trim();
            if (giftMonths > 1 && !text.matches(".* gifted "+giftMonths+" .*")) {
                text += " It's a "+giftMonths+"-month gift!";
            }
            // There are still some types of notifications that don't have
            // this info, and it might be useful
            if (months > 1 && !text.matches(".*\\b"+months+"\\b.*")) {
                String recipient = tags.get("msg-param-recipient-display-name");
                if (StringUtil.isNullOrEmpty(recipient)) {
                    recipient = "They've";
                }
                else {
                    recipient += " has";
                }
                text += " "+recipient+" subscribed for "+months+" months!";
            }
            return new UsernoticeInfo("Notification", text, months, false);
        } else if (tags.isValue("msg-id", "charity") && login.equals("twitch")) {
            return new UsernoticeInfo("Charity", text, months, false);
        } else if (tags.isValue("msg-id", "raid")) {
            return new UsernoticeInfo("Raid", text, months, false);
        } else if (text.equals("reward") && !StringUtil.isNullOrEmpty(message)) {
            // For Bits reward text has "reward" and message what should be in text
            return new UsernoticeInfo("Usernotice", message, months, true);
        } else if (tags.isValueOf("msg-id", "bitsbadgetier")
                && text.equals("bits badge tier notification")
                && tags.hasInteger("msg-param-threshold")) {
            text = String.format("%s just earned a new %,d Bits badge!",
                    user.getDisplayNick(),
                    tags.getInteger("msg-param-threshold", -1));
            return new UsernoticeInfo("Usernotice", text, months, true);
        } else if (tags.isValueOf("msg-id", "announcement")) {
            return new UsernoticeInfo("Announcement", text, months, false);
        } else if (tags.isValue("msg-id", "modiversary")) {
            // Twitch omits the username from system-msg for mod anniversary.
            // Match the name anywhere (whole word) so a reworded or fixed
            // message that already names the user isn't given it twice.
            if (!containsWord(text, user.getDisplayNick()) && !containsWord(text, login)) {
                text = user.getDisplayNick() + " " + text;
            }
            return new UsernoticeInfo("Usernotice", text, months, false);
        } else if (tags.isValue("msg-id", "viewermilestone")
                && tags.isValue("msg-param-category", "watch-streak")) {
            // Own label so Highlight/Ignore can target it with start:[Watch Streak]
            return new UsernoticeInfo("Watch Streak", text, months, false);
        } else {
            // Just output like this if unknown, since Twitch keeps adding
            // new messages types for this
            return new UsernoticeInfo("Usernotice", text, months, false);
        }
    }

    /**
     * Whether {@code word} occurs in {@code text} as a whole word, ignoring
     * case. Returns false if either is null or empty.
     */
    private static boolean containsWord(String text, String word) {
        if (StringUtil.isNullOrEmpty(text, word)) {
            return false;
        }
        // Unicode-aware boundaries so localized display names match too
        return Pattern.compile("\\b"+Pattern.quote(word)+"\\b",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS)
                .matcher(text).find();
    }

    public Set<String> getOpenChannels() {
        synchronized(openChannels) {
            return new HashSet<>(openChannels);
        }
    }
    
    /**
     * Channels that should be joined after reconnecting: all open channels and
     * those that were scheduled to be joined, but not attempted yet.
     *
     * @return A new Set of channel names (with leading #)
     */
    public Set<String> getChannelsToRejoin() {
        Set<String> result;
        // Read before the open channels, since channels move from here to there
        synchronized(pendingJoins) {
            result = new HashSet<>(pendingJoins);
        }
        result.addAll(getOpenChannels());
        return result;
    }
    
    public Set<Room> getOpenRooms() {
        Set<String> chans = getOpenChannels();
        Set<Room> result = new HashSet<>();
        for (String chan : chans) {
            result.add(rooms.getRoom(chan));
        }
        return result;
    }
    
    public Room getRoomByChannel(String channel) {
        return rooms.getRoom(channel);
    }
    
    /**
     * Gets the reconnection delay based on the number of attempts.
     * 
     * @param attempt The number of attempts
     * @return The delay in seconds
     */
    private int getReconnectionDelay(int attempt) {
        if (attempt < 1 || attempt > RECONNECTION_DELAY.length) {
            return getMaxReconnectionDelay();
        }
        return RECONNECTION_DELAY[attempt-1];
    }
    
    public int getState() {
        return irc.getState();
    }
    
    public boolean isOffline() {
        return irc.isOffline();
    }
    
    public boolean isRegistered() {
        return irc.isRegistered();
    }

    /**
     * Checks if actually joined to the given channel.
     *
     * @param channel
     * @return
     */
    public boolean onChannel(String channel) {
        return onChannel(channel, false);
    }

    public Set<String> getJoinedChannels() {
        return irc.getJoinedChannels();
    }
    
    public boolean isChannelOpen(String channel) {
        return openChannels.contains(channel);
    }
    
    public void closeChannel(String channel) {
        if (channel.equals(WhisperManager.WHISPER_CHANNEL)) {
            return;
        }
        partChannel(channel);
        openChannels.remove(channel);
        pendingJoins.remove(channel);
        users.clear(channel);
        irc.cancelJoinAttempt(channel);
    }
    
    public void setAllOffline() {
        users.setAllOffline();
    }
    
    public void rejoinChannel(String channel) {
        if (onChannel(channel)) {
            irc.rejoinChannel.add(channel);
            partChannel(channel);
        }
    }
    
    public void partChannel(String channel) {
        if (onChannel(channel)) {
            irc.partChannel(channel);
        }
    }

    /**
     * Checks if actually joined to the given channel and also, if not,
     * optionally outputs a message to inform the user about it.
     *
     * @param channel
     * @param showMessage
     * @return
     */
    public boolean onChannel(String channel, boolean showMessage) {
        boolean onChannel = irc.joinedChannels.contains(channel);
        if (showMessage && !onChannel) {
            if (channel == null || channel.isEmpty()) {
                listener.onInfo("Not in a channel");
            } else {
                listener.onInfo("Not in this channel (" + channel + ")");
            }
        }
        return onChannel;
    }

    public boolean onOwnerChannel(String ownerChannel) {
        if (irc.joinedChannels.contains(ownerChannel)) {
            return true;
        }
        for (Room room : rooms.getRoomsByOwner(ownerChannel)) {
            if (irc.joinedChannels.contains(room.getChannel())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Actually performs the reconnect.
     */
    protected void reconnect() {
        cancelReconnectionTimer();
        
        //listener.onGlobalInfo("Attempting to reconnect.. ("+irc.connectionAttempts+"/"+maxReconnectionAttempts+")");
        connect();
    }
    
    private boolean cancelReconnectionTimer() {
        if (reconnectionTimer != null) {
            reconnectionTimer.cancel();
            reconnectionTimer = null;
            return true;
        }
        return false;
    }
    
    /**
     * This actually connects to the server. All data necessary for connecting
     * should already be present at this point, however it still checks again if
     * it exists.
     * 
     * Even if connected, this will store the given data and potentially use it
     * for reconnecting.
     * 
     * @param server The server address to connect to
     * @param serverPorts The server ports to connect to (comma-separated list)
     * @param username The username to use for connecting
     * @param password The password
     * @param autojoin The channels to join after connecting
     */
    public void connect(String server, String serverPorts, String username,
            String password, String[] autojoin) {
        this.server = server;
        this.serverPorts = serverPorts;
        this.username = username;
        users.setLocalUsername(username);
        this.password = password;
        this.autojoin = autojoin;
        synchronized(pendingJoins) {
            // Replaces any channels left over from the previous connection
            pendingJoins.clear();
            for (String channel : autojoin) {
                pendingJoins.add(StringUtil.toLowerCase(channel));
            }
        }
        connect();
    }
    
    public void setLogin(String username, String password) {
        if (username.equals(this.username) && password.equals(this.password)) {
            // Nothing changed
            return;
        }
        this.username = username;
        this.password = password;
        users.setLocalUsername(username);
        if (irc.getState() != Irc.STATE_OFFLINE) {
            disconnect();
            reconnect();
        }
    }
    
    /**
     * Connect to the main connection based on the current login data. Will only
     * connect it not already connected/connecting.
     */
    private void connect() {
        if (irc.getState() <= Irc.STATE_OFFLINE) {
            cancelReconnectionTimer();
            new Thread("IRC connect") {
                @Override
                public void run() {
                    irc.connect(server, serverPorts, username, password, getSecuredPorts());
                }
            }.start();
        } else {
            listener.onConnectError("Already connected or connecting.");
        }
    }
    
    private Collection<Integer> getSecuredPorts() {
        List setting = settings.getList("securedPorts");
        Collection<Integer> result = new HashSet<>();
        for (Object value : setting) {
            result.add(((Long)value).intValue());
        }
        return result;
    }
    
    public User getSpecialUser() {
        return users.specialUser;
    }
    
    /**
     * Gets the maximum reconnection delay defined.
     * 
     * @return The delay in seconds
     */
    private int getMaxReconnectionDelay() {
        return RECONNECTION_DELAY[RECONNECTION_DELAY.length - 1];
    }
    
    
    /**
     * Disconnect from the server or cancel trying to reconnect.
     *
     * @return true if the disconnect did something, or false if not actually
     * connected
     */
    public boolean disconnect() {
        if (cancelReconnectionTimer()) {
            listener.onGlobalInfo("Canceled reconnecting");
            irc.setState(Irc.STATE_OFFLINE);
            irc.connectionAttempts = 0;
        }
        return irc.disconnect();
    }
    
    public void quit() {
        irc.disconnect();
    }

    public String getConnectionInfo() {
        if (irc.getConnectionInfo() == null) {
            return "Not connected.";
        }
        return String.format("Connected to: %s (%s, %s channels)",
                irc.getConnectionInfo(),
                irc.getConnectedSince(),
                irc.joinedChannels.size());
    }
    
    public boolean autoRequestModsEnabled() {
        return settings.getBoolean("autoRequestMods");
    }
    
    public User localUserJoined(String channel) {
        return userJoined(channel, username);
    }
    
    public User getLocalUser(String channel) {
        return users.getUser(rooms.getRoom(channel), username);
    }
    
    public void sendRaw(String text) {
        irc.send(text);
    }
    
    public void command(String channel, String command, String parameters,
                        String msgId) {
        twitchCommands.command(channel, msgId, command, parameters);
    }
    
    public void addNewCommands(Commands commands, TwitchClient client) {
        twitchCommands.addNewCommands(commands, client);
    }
    
    public void sendCommandMessage(String channel, String message, String echo) {
        sendCommandMessage(channel, message, echo, MsgTags.EMPTY);
    }
    
    /**
     * Send a spam protected command to a channel, with the given echo message
     * that will be displayed to the user.
     * 
     * This doesn't check if you're actually on the channel.
     *
     * @param channel The channel to send the message to
     * @param message The message to send (e.g. a moderation command)
     * @param echo The message to display to the user
     * @param tags
     */
    public void sendCommandMessage(String channel, String message, String echo,
            MsgTags tags) {
        if (sendSpamProtectedMessage(channel, message, false, tags)) {
            info(channel, echo, null);
        } else {
            info(channel, "# Command not sent to prevent ban: " + message, null);
        }
    }
    
    public boolean sendSpamProtectedMessage(String channel, String message, boolean action) {
        return sendSpamProtectedMessage(channel, message, action, MsgTags.EMPTY);
    }
    
    /**
     * Tries to send a spam protected message, which will either be send or not,
     * depending on the status of the spam protection.
     * 
     * <p>This doesn't check if you're actually on the channel.</p>
     *
     * @param channel The channel to send the message to
     * @param message The message to send
     * @param action
     * @return true if the message was send, false otherwise
     */
    public boolean sendSpamProtectedMessage(String channel, String message,
            boolean action, MsgTags tags) {
        if (!spamProtection.check()) {
            return false;
        } else {
            if (settings.getLong("emojiZWJ") == 2) {
                message = EmojiUtil.encodeZWJ(message);
            }
            if (Helper.isChatroomChannel(channel)) {
                sentMessages.messageSent(channel, message);
            }
            spamProtection.increase();
            if (action) {
                irc.sendActionMessage(channel, message);
            } else {
                irc.sendMessage(channel, message, tags);
            }
            return true;
        }
    }

    public int getNumJoinedChannels() {
        return irc.joinedChannels.size();
    }
    
    

    private void join(String channel) {
        pendingJoins.add(StringUtil.toLowerCase(channel));
        irc.joinChannel(channel);
    }
    
    /**
     * Joins the channel with the given name, but only if the channel name
     * is deemed valid, it's possible to join channels at this point and we are
     * not already on the channel.
     * 
     * @param channel The name of the channel, with or without leading '#'.
     */
    public void joinChannel(String channel) {
        Set<String> channels = new HashSet<>();
        channels.add(channel);
        joinChannels(channels);
    }
    
    /**
     * Set what channels should be joined first when reconnecting. The
     * supplier is called on the IRC thread, so it must not access Swing
     * state.
     *
     * @param priority Supplies channel names (with leading #) in the order
     * they should be joined, may return null
     */
    public void setJoinPrioritySupplier(Supplier<List<String>> priority) {
        this.joinPrioritySupplier = priority;
    }
    
    /**
     * Order channels for joining.
     *
     * @param open The channels to join
     * @param priority Channels to join first, in this order, may be null;
     * entries not in {@code open} are ignored
     * @return The prioritized channels, then the rest in alphabetical order
     */
    static Set<String> orderForJoin(Set<String> open, List<String> priority) {
        Set<String> result = new LinkedHashSet<>();
        if (priority != null) {
            for (String channel : priority) {
                if (open.contains(channel)) {
                    result.add(channel);
                }
            }
        }
        List<String> rest = new ArrayList<>(open);
        Collections.sort(rest);
        result.addAll(rest);
        return result;
    }
    
    /**
     * Join a rename of channels. Sorts out invalid channels and outputs an error
     * message, then joins the valid channels.
     *
     * @param channels Set of channelnames (valid/invalid, leading # or not).
     */
    public void joinChannels(Set<String> channels) {
        Set<String> valid = new LinkedHashSet<>();
        Set<String> invalid = new LinkedHashSet<>();
        Set<String> rooms = new LinkedHashSet<>();
        for (String channel : channels) {
            String checkedChannel = Helper.toValidChannel(channel);
            if (checkedChannel == null) {
                invalid.add(channel);
            } else if (checkedChannel.startsWith("#chatrooms:")) {
                rooms.add(channel);
            } else {
                valid.add(checkedChannel);
            }
        }
        for (String channel : invalid) {
            listener.onJoinError(channels, channel, JoinError.INVALID_NAME);
        }
        for (String channel : rooms) {
            listener.onJoinError(channels, channel, JoinError.ROOM);
        }
        joinValidChannels(valid);
    }

    /**
     * Joins the valid channels. If offline, opens the connect dialog with the
     * valid channels already entered.
     * 
     * @param valid A Set of valid channels (valid names, with leading #).
     */
    private void joinValidChannels(Set<String> valid) {
        if (valid.isEmpty()) {
        } else if (!irc.isRegistered()) {
            listener.onJoinError(valid, null, JoinError.NOT_REGISTERED);
        } else {
            List<String> toJoin = new ArrayList<>();
            for (String channel : valid) {
                if (onChannel(channel)) {
                    listener.onJoinError(valid, channel, JoinError.ALREADY_JOINED);
                }
                else {
                    toJoin.add(channel);
                }
            }
            if (!toJoin.isEmpty()) {
                listener.onJoinScheduled(toJoin);
                for (String channel : toJoin) {
                    join(channel);
                }
            }
        }
    }

    /**
     * IRC Connection which handles the messages (manages users, special
     * messages etc.) and redirects them to the listener accordingly.
     */
    private class IrcConnection extends Irc {
        
        /**
         * How many times was tried to connect. Reset when the connection is
         * fully established (registered).
         */
        private int connectionAttempts = 0;

        private final JoinChecker joinChecker = new JoinChecker(this);
        
        /**
         * Channels that this connection has joined. This is per connection, so
         * the main and secondary connection have different data here.
         */
        private final Set<String> joinedChannels = Collections.synchronizedSet(new HashSet<>());
        
        private final Set<String> rejoinChannel = Collections.synchronizedSet(new HashSet<>());
        
        /**
         * The prefix used for debug messages, so it can be determined which
         * connection it is from.
         */
        private final String idPrefix;
        
        /**
         * This only applies to irc2. This is reset on every new connection.
         * It's set to true once either a JOIN or a userlist from any channel
         * is received. It roughly indicates that the connection has probably
         * started to receive users.
         */
        private final Set<String> userlistReceived = Collections.synchronizedSet(
                new HashSet<>());
        
        
        public IrcConnection(String id) {
            super(id);
            this.idPrefix= "["+id+"] ";
        }
        
        public Set<String> getJoinedChannels() {
            synchronized (joinedChannels) {
                return new HashSet<>(joinedChannels);
            }
        }
        
        public boolean onChannel(String channel) {
            return joinedChannels.contains(channel);
        }

        public boolean primaryOnChannel(String channel) {
            return irc.onChannel(channel);
        }
        
        @Override
        void onUserlist(String channel, String[] nicknames) {
            channel = StringUtil.toLowerCase(channel);
            if (isChannelOpen(channel)) {
                
                /**
                 * Don't clear userlist just yet if only local name is in the
                 * userlist, which may mean that the actual userlist is send
                 * using JOINs later.
                 */
                if (nicknames.length == 1
                        && nicknames[0].equalsIgnoreCase(username)) {
                    localUserJoined(channel);
                    return;
                }
                
                /**
                 * Clear current userlist before adding the new userlist if this
                 * is the first time receiving the userlist this connection.
                 */
                if (!userlistReceived.contains(channel)) {
                    clearUserlist(channel);
                }
                userlistReceived.add(channel);
                for (String nick : nicknames) {
                    userJoined(channel, nick);
                }
            }
        }
        
        @Override
        public void debug(String line) {
            LOGGER.info(idPrefix+line);
        }

        @Override
        void onConnectionPrepare(String server) {
            listener.onConnectionPrepare(server);
        }
        
        @Override
        void onConnectionAttempt(String server, int port, boolean secured) {
            connectionAttempts++;
            if (this != irc) {
                return;
            }
            listener.onConnectAttempt(server, port, secured);
        }
        
        @Override
        void onConnectionAttemptCancel() {
            listener.onGlobalInfo(Language.getString("chat.cancelConnect"));
        }
        
        @Override
        void onConnect() {
            if (this == irc) {
                send("CAP REQ :twitch.tv/tags");
                send("CAP REQ :twitch.tv/commands");
                if (settings.getBoolean("membershipEnabled")) {
                    send("CAP REQ :twitch.tv/membership");
                }
                send("CAP END");
                //send("TWITCHCLIENT 4");
            }
            userlistReceived.clear();
        }

        @Override
        void onRegistered() {
            connectionAttempts = 1;

            if (this != irc) {
                return;
            }

            long downtime = uptimeTracker.onConnect();
            if (downtime > 0) {
                lastDowntimeDurationMs = downtime;
                lastDowntimeGapEndMs = System.currentTimeMillis();
                downtimeGeneration.incrementAndGet();
                listener.onGlobalInfo("Downtime: "+DateTime.duration(downtime, DateTime.Formatting.NO_ZERO_VALUES)
                        +" (since "+DateTime.formatFullDatetime(System.currentTimeMillis()-downtime)+")");
            }

            if (autojoin != null) {
                List<String> toJoin = new ArrayList<>();
                for (String channel : autojoin) {
                    // May have been closed while still trying to connect
                    if (pendingJoins.contains(StringUtil.toLowerCase(channel))) {
                        toJoin.add(channel);
                    }
                }
                listener.onJoinScheduled(toJoin);
                for (String channel : toJoin) {
                    join(channel);
                }
                /**
                 * Only use autojoin once, to prevent it from being used on
                 * reconnect (open channels should be used for that).
                 */
                autojoin = null;
            } else {
                Supplier<List<String>> priority = joinPrioritySupplier;
                joinChannels(orderForJoin(getChannelsToRejoin(), priority == null ? null : priority.get()));
            }
            listener.onRegistered();
        }
        
        @Override
        void onDisconnect(int reason, String reasonMessage) {
            joinedChannels.clear();
            joinChecker.cancelAll();
            
            if (this == irc) {
                channelStates.reset();
                listener.onGlobalInfo(Language.getString("chat.disconnected")
                        +Helper.makeDisconnectReason(reason, reasonMessage));

                if (reason != Irc.REQUESTED_DISCONNECT) {
                    if (irc.shouldCancelConnecting()) {
                        listener.onGlobalInfo("Canceled reconnecting");
                        connectionAttempts = 0;
                    }
                    else {
                        startReconnectTimer(reason);
                    }
                } else {
                    connectionAttempts = 0;
                }
                listener.onDisconnect(reason, reasonMessage);
            }
        }
        
        private void startReconnectTimer(int reason) {
            if (reconnectionTimer == null) {
                if (connectionAttempts > maxReconnectionAttempts
                        && maxReconnectionAttempts > -1) {
                    listener.onGlobalInfo("Gave up reconnecting. :(");
                } else {
                    int delay = getReconnectionDelay(connectionAttempts);
                    listener.onGlobalInfo(String.format(
                            "Attempting to reconnect in %s seconds.. (%s/%s)",
                            delay,
                            irc.connectionAttempts,
                            maxReconnectionAttempts < 0 ? "∞" : maxReconnectionAttempts));
                    setState(Irc.STATE_RECONNECTING);
                    reconnectionTimer = new Timer();
                    reconnectionTimer.schedule(getReconnectionTimerTask(), delay * 1000L);
                }
            }
        }

        @Override
        void onJoinAttempt(String channel) {
            channel = StringUtil.toLowerCase(channel);
            joinChecker.joinAttempt(channel);
            if (this == irc) {
                listener.onJoinAttempt(rooms.getRoom(channel));
                openChannels.add(channel);
                pendingJoins.remove(channel);
            }
        }

        @Override
        void onJoin(String channel, String nick) {
            channel = StringUtil.toLowerCase(channel);
            if (nick.equalsIgnoreCase(username)) {
                /**
                 * Local user has joined a channel.
                 */
                joinChecker.cancel(channel);
                debug("JOINED: " + channel);
                User user = userJoined(channel, nick);
                boolean onChannel = onChannel(channel);
                // Change before notifying listener
                joinedChannels.add(channel);
                if (this == irc && !onChannel) {
                    listener.onChannelJoined(user);
                }
            } else {
                /**
                 * Another user has joined a channel we are currently in.
                 */
                if (isChannelOpen(channel)) {
                    if (!userlistReceived.contains(channel)) {
                        clearUserlist(channel);
                        // Add local user again, must be on this channel but
                        // may not be in the batch of joins again
                        localUserJoined(channel);
                    }
                    User user = userJoined(channel, nick);
                    listener.onJoin(user);
                    userlistReceived.add(channel);
                }
            }
        }
        
        private void clearUserlist(String channel) {
            //System.out.println("userlist cleared"+channel);
            users.setAllOffline(channel);
            listener.onUserlistCleared(channel);
        }
        
        public void cancelJoinAttempt(String channel) {
            joinChecker.cancel(channel);
        }

        @Override
        void onPart(String channel, String nick) {
            channel = StringUtil.toLowerCase(channel);
            if (nick.isEmpty()) {
                return;
            }
            if (!onChannel(channel)) {
                return;
            }
            if (nick.equalsIgnoreCase(username)) {
                boolean rejoin = false;
                /**
                 * Local User Leaving Channel
                 */
                joinChecker.cancel(channel);
                if (this == irc) {
                    userOffline(channel, nick);
                }
                joinedChannels.remove(channel);
                if (this == irc) {
                    if (rejoinChannel.contains(channel)) {
                        rejoinChannel.remove(channel);
                        listener.onChannelLeft(rooms.getRoom(channel), false);
                        rejoin = true;
                    }
                    else {
                        // Remove users for this channel, clearing the userlist in the
                        // GUI shouldn't be necessary if this channel is closed since
                        // the GUI userlist is removed as well.
                        users.clear(channel);
                        listener.onChannelLeft(rooms.getRoom(channel), true);
                    }
                    channelStates.reset(channel);
                }
                // Leaving the channel on the userlist connection means
                // the userlist can no longer be considered as received for
                // this channel.
                userlistReceived.remove(channel);
                debug("PARTED: "+channel);
                if (rejoin) {
                    joinChannel(channel);
                }
            } else {
                if (isChannelOpen(channel)) {
                    User user = userOffline(channel, nick);
                    listener.onPart(user);
                }
            }
        }

        @Override
        void onModeChange(String channel, String nick, boolean modeAdded, String mode, String prefix) {
            channel = StringUtil.toLowerCase(channel);
            if (!onChannel(channel)) {
                return;
            }
            User user = getUser(channel, nick);
            if (modeAdded) {
                user.setMode(mode);
                if (mode.equals("o")) {
                    if (this == irc) {
                        listener.onMod(user);
                    }
                    if (!isUserlistLoaded(channel)) {
                        userJoined(user);
                    }
                }
            } else {
                user.setMode("");
                if (mode.equals("o")) {
                    if (this == irc) {
                        listener.onUnmod(user);
                    }
                }
            }
            // Notify userlist to update the changed user, but only if he is still
            // in the channel
            if (user.isOnline()) {
                listener.onUserUpdated(user);
            }
        }
        
        private void updateUserFromTags(User user, MsgTags tags) {
            boolean changed = UserTagsUtil.updateUserFromTags(user, tags);
            
            if (changed && user != users.specialUser) {
                listener.onUserUpdated(user);
            }
        }

        @Override
        void onChannelMessage(String channel, String nick, String from, String text,
                MsgTags tags, boolean action) {
            channel = StringUtil.toLowerCase(channel);
            if (this != irc) {
                return;
            }
            if (nick.isEmpty()) {
                return;
            }
            if (onChannel(channel)) {
                if (settings.getBoolean("twitchnotifyAsInfo") && nick.equals("twitchnotify")) {
                    // Just output as Notification, subs shouldn't come over this anymore (soon),
                    // but just in case
                    info(channel, "[Notification] "+text, tags);
                } else {
                    User user = userJoined(channel, nick);
                    updateUserFromTags(user, tags);
                    if (!user.getName().equals(username) || !sentMessages.shouldHide(channel, text)) {
                        // Don't show if own name and message was sent recently,
                        // to prevent echo message from being shown in chatrooms
                        listener.onChannelMessage(user, text, action, tags);
                    }
                }
            }
        }

        @Override
        void onNotice(String nick, String from, String text) {
            if (this != irc) {
                return;
            }
            // Should only be from the server for now
            listener.onNotice(text);
        }
        
        @Override
        void onNotice(String channel, String text, MsgTags tags) {
            channel = StringUtil.toLowerCase(channel);
            if (this != irc) {
                return;
            }
            String msg_id = tags.get("msg-id");
            if (msg_id != null && msg_id.startsWith("whisper_")) {
                listener.onInfo(text);
            } else if (onChannel(channel)) {
                infoMessage(channel, text, tags);
            } else if (isChannelOpen(channel)) {
                infoMessage(channel, text, tags);
                
                Room room = rooms.getRoom(channel);
                if (room.isChatroom()) {
                    if (tags.isValue("msg-id", "no_permission")) {
                        info(room, "Cancelled trying to join channel.", null);
                        joinChecker.cancel(channel);
                    }
                }
            } else {
                listener.onInfo(String.format("[Info/%s] %s", rooms.getRoom(channel), text));
            }
        }
        
        private class GiftedSubCombiner {

            private final List<String> recipients = new ArrayList<>();
            private User gifter;
            private String subPlan;
            private String text;
            private Timer timer;
            
            public synchronized void add(User user, String text, String message, int months, String emotes, MsgTags tags) {
                String recipient = tags.get("msg-param-recipient-display-name");
                String plan = tags.get("msg-param-sub-plan");
                boolean outputDirectly = message != null && !message.isEmpty();
                if (recipient == null || plan == null) {
                    outputDirectly = true;
                }
                if (outputDirectly) {
                    flush();
                    listener.onSubscriberNotification(user, text, message, months, tags);
                    return;
                }
                if (gifter != user || !subPlan.equals(plan)) {
                    flush();
                }
                int MAX_RECIPIENTS_PER_MESSAGE = 20;
                if (recipients.size() == MAX_RECIPIENTS_PER_MESSAGE) {
                    flush();
                }
                this.gifter = user;
                this.subPlan = plan;
                recipients.add(recipient);
                if (recipients.size() == 1) {
                    // First sub of this group
                    this.text = text;
                    timer = new Timer(true);
                    int COMBINE_INTERVAL = 1000;
                    timer.schedule(new TimerTask() {

                        @Override
                        public void run() {
                            flush();
                        }
                    }, COMBINE_INTERVAL);
                }
            }
            
            private synchronized void flush() {
                if (recipients.isEmpty()) {
                    return;
                }
                StringBuilder b = new StringBuilder(text);
                if (recipients.size() > 1) {
                    b.append(" And also to: ");
                    for (int i = 1; i < recipients.size(); i++) {
                        String displayName = recipients.get(i);
                        if (i > 1) {
                            b.append(", ");
                        }
                        b.append(displayName);
                    }
                    b.append(" (").append(recipients.size()).append(" total)");
                }
                listener.onSubscriberNotification(gifter, b.toString(), null, -1, MsgTags.EMPTY);
                this.gifter = null;
                this.text = null;
                this.subPlan = null;
                recipients.clear();
                timer.cancel();
                timer = null;
            }
            
        }
        
        /**
         * Disable for now, since it didn't work very well:
         * - Delay until the message is output (should maybe look for how many
         * subs there are in the summary mesage)
         * - Makes less sense now since each user seems to have the months shown
         * now for gifted subs as well, since the cumulative subs update
         */
//        private final GiftedSubCombiner giftedSubCombiner = new GiftedSubCombiner();
        
        @Override
        void onUsernotice(String channel, String message, MsgTags tags) {
            if (tags.isEmpty()) {
                return;
            }
            if (!onChannel(channel)) {
                return;
            }
            if (tags.isValue("msg-id", "sharedchatnotice")) {
                // Overwrite msg-id with original msg-id, so it can be handled properly here
                tags = MsgTags.addTag(tags, "msg-id", tags.get("source-msg-id"));
            }
            String login = tags.get("login");
            String initialText = makeInitialUsernoticeText(tags, login);
            if (initialText == null) {
                return;
            }
            User user = userJoined(channel, login);
            updateUserFromTags(user, tags);

            UsernoticeInfo info = makeUsernoticeInfo(user, tags, initialText, message);
            if (info == null) {
                return;
            }
            String attachedMessage = info.dropAttachedMessage() ? null : message;
            if (tags.isValueOf("msg-id", "resub", "sub", "subgift", "anonsubgift")) {
                listener.onSubscriberNotification(user, info.text(), attachedMessage, info.months(), tags);
            } else {
                listener.onUsernotice(info.type(), user, info.text(), attachedMessage, tags);
            }
        }

        @Override
        void onQueryMessage(String nick, String from, String text) {
            if (this != irc) {
                return;
            }
            if (nick.startsWith("*")) {
                listener.onSpecialMessage(nick, text);
            }
            if (nick.equals("jtv")) {
                listener.onInfo("[Info] "+text);
            }
        }

        /**
         * Any kind of info message. This can be either from jtv (legacy) or the
         * new NOTICE messages to the channel.
         * 
         * @param channel
         * @param text 
         * @param tags The associated tags, may be empty (never null)
         */
        private void infoMessage(String channel, String text, MsgTags tags) {
            if (text.startsWith("The moderators of")) {
                parseModeratorsList(text, channel);
            } else {
                info(channel, "[Info] " + text, tags);
            }
            if (text.startsWith("The VIPs of this channel are")) {
                List<String> vipsList = TwitchCommands.parseModsList(text);
                info(channel, "There are "+vipsList.size()+" VIPs on this channel.", null);
            }
        }

        /**
         * Counts the moderators in the /mods response and outputs the count.
         *
         * @param text The mesasge from jtv containing the comma-separated
         * moderator list.
         * @param channel The channel the moderators list was received on, or
         * {@literal null} if the channel is unknown
         */
        private void parseModeratorsList(String text, String channel) {

            // Get list of users from message
            List<String> modsList = TwitchCommands.parseModsList(text);
            users.modsListReceived(rooms.getRoom(channel), modsList);

            /**
             * Output messages only if either:
             *
             * a) No /mod response is currently expected to be silent Or b) The
             * channel was detected (TC3 or through guessing) and is not on the
             * list of channels with a /mod response expected to be silent
             *
             * a) has to be checked first, because b) might remove the channel,
             * so a) might be true even if it shouldn't be
             */
            if (!twitchCommands.waitingForModsSilent()
                    || (channel != null && !twitchCommands.removeModsSilent(channel))) {
                info(channel, "[Info] " + text, null);

                // Output appropriate message
                if (!modsList.isEmpty()) {
                    info(channel, "There are " + modsList.size() + " mods for this channel.", null);
                } else {
                    info(channel, "There are no mods for this channel.", null);
                }
            } else {
                debug("Silent mods list (" + channel + ")");
            }
        }

        /**
         * Inform the user that a channel was cleared. If {@literal channel} is
         * not {@literal null}, then it is output to that channel. Otherwise it
         * is output to the current channel.
         *
         * @param channel The channel that was cleared, or {@literal null} if
         * the channel is unknown
         */
        private void channelCleared(String channel) {
            listener.onChannelCleared(rooms.getRoom(channel));
        }

        @Override
        void onWhoResponse(String channel, String nickname) {
            // Not working on Twitch Chat anyway
        }

        @Override
        protected void setState(int state) {
            super.setState(state);
            listener.onConnectionStateChanged(state);
        }

        /**
         * Checks if the given channel should be open.
         *
         * @param channel The channel name
         * @return
         */
        public boolean isChannelOpen(String channel) {
            return openChannels.contains(channel);
        }

        @Override
        public void raw(String text) {
            uptimeTracker.heartbeat();
            listener.onRawReceived(idPrefix+text);
        }

        @Override
        public void sent(String text) {
            if (text.startsWith("PASS")) {
                listener.onRawSent(idPrefix+"PASS <password>");
            } else {
                listener.onRawSent(idPrefix+text);
            }
        }
        
        @Override
        public void onUserstate(String channel, MsgTags tags) {
            channel = StringUtil.toLowerCase(channel);
            if (onChannel(channel)) {
                updateUserstate(channel, tags);
            }
        }
        
        @Override
        public void onGlobalUserstate(MsgTags tags) {
            updateUserstate(null, tags);
        }
        
        private void updateUserstate(String channel, MsgTags tags) {
            if (channel != null) {
                /**
                 * Update state for the local user in the given channel, also
                 * assuming the user is now in that channel and thus adding the
                 * user if necessary.
                 */
                User user = localUserJoined(channel);
                updateUserFromTags(user, tags);
            } else {
                /**
                 * Update all existing users with the local name, assuming that
                 * all the state is global if no channel is given.
                 */
                for (User user : users.getUsersByName(username)) {
                    updateUserFromTags(user, tags);
                }
            }

            /**
             * Update special user which can be used to initialize newly created
             * local users on other channels. This may be necessary when some
             * info is only being send in the GLOBALUSERSTATE command, which may
             * not be send after every join or message.
             * 
             * This may be updated with local and global info, however only the
             * global info is used to initialize newly created local users.
             */
            updateUserFromTags(users.specialUser, tags);
            
            //--------------------------
            // Emotesets
            //--------------------------
            listener.onEmotesets(channel, Emoticons.parseEmotesets(tags.get("emote-sets")));
        }
        
        @Override
        public void onClearChat(MsgTags tags, String channel, 
                String nick) {
            channel = StringUtil.toLowerCase(channel);
            if (nick != null) {
                // A single user was timed out/banned
                User user = users.getUserIfExists(channel, nick);
                if (user != null) {
                    long duration = tags.getLong("ban-duration", -1);
                    String reason = tags.get("ban-reason", "");
                    String targetMsgId = tags.get("target-msg-id", null);
                    if (isChannelOpen(user.getChannel())) {
                        listener.onBan(user, duration, reason, targetMsgId);
                    }
                }
            } else {
                // No nick specified means the channel is cleared
                channelCleared(channel);
            }
        }
        
        @Override
        public void onClearMsg(MsgTags tags, String channel, String msg) {
            channel = StringUtil.toLowerCase(channel);
            String login = tags.get("login");
            String targetMsgId = tags.get("target-msg-id");
            if (!StringUtil.isNullOrEmpty(login, targetMsgId)) {
                User user = users.getUserIfExists(channel, login);
                if (user != null) {
                    listener.onMsgDeleted(user, targetMsgId, msg);
                }
            }
        }
        
        @Override
        public void onChannelCommand(MsgTags tags, String nick,
                String channel, String command, String trailing) {
            channel = StringUtil.toLowerCase(channel);
            if (command.equals("ROOMSTATE")) {
                if (!tags.isEmpty()) {
                    /**
                     * ROOMSTATE doesn't always have to contain all states, so
                     * only work with those that are actually there (otherwise
                     * they may be inadvertently recognized as false).
                     */
                    if (tags.containsKey("r9k")) {
                        channelStates.setR9kMode(channel, tags.isTrue("r9k"));
                    }
                    if (tags.containsKey("emote-only")) {
                        channelStates.setEmoteOnly(channel, tags.isTrue("emote-only"));
                    }
                    if (tags.containsKey("subs-only")) {
                        channelStates.setSubmode(channel, tags.isTrue("subs-only"));
                    }
                    if (tags.containsKey("slow")) {
                        channelStates.setSlowmode(channel, tags.get("slow"));
                    }
                    if (tags.containsKey("broadcaster-lang")) {
                        channelStates.setLang(channel, tags.get("broadcaster-lang"));
                    }
                    if (tags.containsKey("followers-only")) {
                        channelStates.setFollowersOnly(channel, tags.get("followers-only"));
                    }
                    if (tags.hasValue("room-id")) {
                        listener.onRoomId(channel, tags.get("room-id"));
                        if (Helper.isRegularChannel(channel)) {
                            // Set id for room (this should not run too often to
                            // worry about object creation and stuff)
                            Room roomWithId = Room.createRegularWithId(channel, tags.get("room-id"));
                            rooms.addRoom(roomWithId);
                        }
                    }
                }
            } else if (command.equals("SERVERCHANGE")) {
                info(rooms.getRoom(channel), "*** You may be on the wrong server "
                        + "for this channel. Enter /fixserver to connect to the "
                        + "correct server (which may cause other channels to not "
                        + "work anymore, because Chatty only supports one main "
                        + "connection to a single server). ***", null);
            }
        }
        
        @Override
        public void onCommand(String nick, String command, String parameter, String text, MsgTags tags) {
            if (nick.isEmpty()) {
                return;
            }
            if (command.equals("WHISPER")) {
                User user = userJoined(WhisperManager.WHISPER_CHANNEL, nick);
                updateUserFromTags(user, tags);
                listener.onWhisper(user, text, tags.get("emotes"));
            }
        }
    }

    /**
     * Sets a user as offline, removing the user from the userlist, the user
     * won't be deleted though, for possible further reference
     *
     * @param channel
     * @param name
     * @return
     */
    public User userOffline(String channel, String name) {
        User user = getUser(channel, name);
        if (user != null) {
            user.setOnline(false);
            listener.onUserRemoved(user);
        }
        return user;
    }
    
    /**
     * Sets a user as online, add the user to the userlist if not already
     * online.
     *
     * @param channel The channel the user joined
     * @param name The name of the user
     * @return The User
     */
    public User userJoined(String channel, String name) {
        User user = getUser(channel, name);
        return userJoined(user);
    }

    public User userJoined(User user) {
        if (user.setOnline(true)) {
            user.setFirstSeen();
            if (user.getName().equals(user.getStream())) {
                user.setBroadcaster(true);
            }
            listener.onUserAdded(user);
        }
        return user;
    }
    
    public void info(String channel, String message, MsgTags tags) {
        listener.onInfo(rooms.getRoom(channel), message, tags);
    }
    
    public void info(Room room, String message, MsgTags tags) {
        listener.onInfo(room, message, tags);
    }
    
    public void info(String message) {
        listener.onInfo(message);
    }

    public interface ConnectionListener {

        void onJoinScheduled(Collection<String> channels);
        
        void onJoinAttempt(Room room);

        void onChannelJoined(User user);

        void onChannelLeft(Room room, boolean closeChannel);

        void onJoin(User user);

        void onPart(User user);

        void onUserAdded(User user);

        void onUserRemoved(User user);
        
        void onUserlistCleared(String channel);

        void onUserUpdated(User user);

        void onChannelMessage(User user, String msg, boolean action, MsgTags tags);
        
        void onWhisper(User user, String message, String emotes);

        void onNotice(String message);

        /**
         * An info message to a specific channel, usually intended to be
         * directly output to the user.
         * 
         * <p>The channel should not be null. If no channel is associated, use
         * {@link onInfo(String) onInfo(infoMessage)} instead.</p>
         * 
         * @param channel The channel the info message belongs to
         * @param infoMessage The info message
         */
        void onInfo(Room room, String infoMessage, MsgTags tags);

        /**
         * An info message, usually intended to be directly output to the user.
         * 
         * <p>Since no channel is associated, this is likely to be output to the
         * currently active channel/tab.</p>
         * 
         * @param infoMessage The info message
         */
        void onInfo(String infoMessage);
        
        void onGlobalInfo(String message);

        void onBan(User user, long length, String reason, String targetMsgId);
        
        void onMsgDeleted(User user, String targetMsgId, String msg);

        void onRegistered();
        
        void onDisconnect(int reason, String reasonMessage);

        void onMod(User user);

        void onUnmod(User user);

        void onConnectionStateChanged(int state);
        
        void onConnectionPrepare(String server);
        
        void onConnectAttempt(String server, int port, boolean secured);
        
        void onEmotesets(String channel, Set<String> emotesets);

        void onConnectError(String message);
        
        void onJoinError(Set<String> toJoin, String errorChannel, JoinError error);
        
        void onRawReceived(String text);
        
        void onRawSent(String text);
        
        void onChannelCleared(Room room);
        
        /**
         * A notification in chat for a new subscriber or resub.
         * 
         * @param channel The channel (never null)
         * @param user The User object (may be dummy user object with empty
         * name, but never null)
         * @param text The notification text (never null or empty)
         * @param message The attached message (may be null or empty)
         * @param months The number of subscribed months (may be -1 if invalid)
         * @param emotes The emotes tag, yet to be parsed (may be null)
         */
        void onSubscriberNotification(User user, String text, String message, int months, MsgTags tags);
        
        void onUsernotice(String type, User user, String text, String message, MsgTags tags);
        
        void onSpecialMessage(String name, String message);
        
        void onRoomId(String channel, String id);
        
    }
    
    /**
     * Helps to hide the echo to sent messages in chatrooms.
     */
    private static class SentMessages {
        
        /**
         * How long keep sent messages stored.
         */
        private static final long TIMEOUT = 2000;
        
        private final Map<String, List<Message>> messages = new HashMap<>();
        
        /**
         * Store sent message. Should only be called for chatrooms (or possibly
         * other cases where sent messages are repeated back).
         * 
         * @param channel The channel
         * @param message The text of the message
         */
        public synchronized void messageSent(String channel, String message) {
            if (!messages.containsKey(channel)) {
                messages.put(channel, new ArrayList<>());
            }
            messages.get(channel).add(new Message(channel, message));
        }
        
        /**
         * Check if the given channel and message text is currently stored as
         * a sent message.
         * 
         * @param channel The channel
         * @param message The text of the message
         * @return true if the message was sent and the echo should be hidden,
         * false otherwise
         */
        public synchronized boolean shouldHide(String channel, String message) {
            if (messages.containsKey(channel)) {
                clearOld(channel);
                for (Message m : messages.get(channel)) {
                    if (m.message.equals(message)) {
                        return true;
                    }
                }
            }
            return false;
        }
        
        /**
         * Remove stored messages for the given channel that have expired.
         * 
         * @param channel The channel
         */
        private void clearOld(String channel) {
            messages.get(channel).removeIf(m -> System.currentTimeMillis() - m.time > TIMEOUT);
        }
        
        private static class Message {
            private final String channel;
            private final String message;
            private final long time = System.currentTimeMillis();
            
            public Message(String channel, String message) {
                this.channel = channel;
                this.message = message;
            }
            
            @Override
            public String toString() {
                return channel+" "+message;
            }
        }
        
    }

}
