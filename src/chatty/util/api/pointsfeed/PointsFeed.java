
package chatty.util.api.pointsfeed;

import chatty.util.JSONUtil;
import chatty.util.StringUtil;
import chatty.util.api.eventsub.Connection;
import chatty.util.jws.JWSClient;
import chatty.util.jws.MessageHandler;
import java.net.URI;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

/**
 * Receives channel point redemptions of any channel from the connection the
 * Twitch website uses. This is not an official API, so it may stop working at
 * any time. It connects anonymously, no login is sent.
 *
 * All methods can be called from any thread.
 */
public class PointsFeed {

    private static final Logger LOGGER = Logger.getLogger(PointsFeed.class.getName());

    private static final String LOG_PREFIX = "[PointsFeed] ";
    /**
     * The client id is the public one of the Twitch website, the connection
     * isn't available to registered applications.
     */
    private static final URI SERVER = URI.create("wss://hermes.twitch.tv/v1?clientId=kimne78kx3ncx6brgo4mv6wki5h1ko");
    private static final String TOPIC_PREFIX = "community-points-channel-v1.";
    private static final int DEFAULT_KEEPALIVE_SECONDS = 15;
    private static final int TIMEOUT_CHECK_MILLIS = 5000;
    private static final int MAX_SEEN_REDEMPTIONS = 500;

    /**
     * Looks up the Twitch id of a channel.
     */
    public interface IdLookup {

        /**
         * @param stream The channel name
         * @param result Receives the id, or null if it couldn't be found. Can
         * be called from any thread.
         */
        void request(String stream, Consumer<String> result);
    }

    public interface Listener {

        /**
         * Called once for each redemption in a followed channel, from the
         * connection thread.
         */
        void onRedemption(String stream, RewardRedemption redemption);
    }

    private final IdLookup ids;
    private final Listener listener;
    private final Function<MessageHandler, Connection> connectionFactory;
    private final Timer timeoutTimer = new Timer("PointsFeedTimeout", true);

    private final Object lock = new Object();
    // All of the following must only be accessed while holding the lock
    private final Map<String, Followed> followed = new HashMap<>();
    private final Set<String> seenRedemptions = new LinkedHashSet<>();
    private boolean isEnabled;
    private boolean isReady;
    private Connection connection;
    private Handler currentHandler;

    /**
     * @param ids
     * @param listener
     * @param isEnabled Whether to connect once a channel is followed
     */
    public PointsFeed(IdLookup ids, Listener listener, boolean isEnabled) {
        this(ids, listener, isEnabled, handler -> {
            Connection connection = new Connection(SERVER, handler, 0);
            connection.setDebugPrefix(LOG_PREFIX);
            return connection;
        });
    }

    PointsFeed(IdLookup ids, Listener listener, boolean isEnabled,
            Function<MessageHandler, Connection> connectionFactory) {
        this.ids = ids;
        this.listener = listener;
        this.isEnabled = isEnabled;
        this.connectionFactory = connectionFactory;
        timeoutTimer.schedule(new TimerTask() {

            @Override
            public void run() {
                checkTimeout();
            }
        }, TIMEOUT_CHECK_MILLIS, TIMEOUT_CHECK_MILLIS);
    }

    /**
     * Follow the redemptions of a channel. Does nothing if already followed,
     * except trying again if the channel id couldn't be found before.
     *
     * @param stream The channel name, ignored if null or empty
     */
    public void listen(String stream) {
        if (StringUtil.isNullOrEmpty(stream)) {
            return;
        }
        Followed entry;
        synchronized (lock) {
            entry = followed.computeIfAbsent(stream, s -> new Followed());
            connectIfNecessary();
            if (entry.isIdRequested) {
                return;
            }
            entry.isIdRequested = true;
        }
        ids.request(stream, id -> setId(stream, entry, id));
    }

    /**
     * Stop following the redemptions of a channel.
     *
     * @param stream The channel name, ignored if null or empty
     */
    public void unlisten(String stream) {
        if (StringUtil.isNullOrEmpty(stream)) {
            return;
        }
        synchronized (lock) {
            Followed entry = followed.remove(stream);
            if (entry != null && entry.subscriptionId != null) {
                JSONObject unsubscribe = new JSONObject();
                unsubscribe.put("id", entry.subscriptionId);
                send(UUID.randomUUID().toString(), "unsubscribe", unsubscribe);
            }
        }
    }

    /**
     * Connect or disconnect. Followed channels are remembered while disabled.
     *
     * @param isEnabled
     */
    public void setEnabled(boolean isEnabled) {
        synchronized (lock) {
            this.isEnabled = isEnabled;
            if (isEnabled) {
                connectIfNecessary();
            }
            else {
                closeConnection();
            }
        }
    }

    /**
     * Disconnect for good, for when the program is closed.
     */
    public void disconnect() {
        timeoutTimer.cancel();
        setEnabled(false);
    }

    /**
     * @return A textual representation of the current state
     */
    public String getStatus() {
        synchronized (lock) {
            if (!isEnabled) {
                return "Disabled.";
            }
            long accepted = followed.values().stream().filter(e -> e.isAccepted).count();
            return String.format("Channels: %d/%d %s",
                    accepted,
                    followed.size(),
                    connection == null ? "Not connected." : connection.getStatus());
        }
    }

    private void checkTimeout() {
        Connection current;
        synchronized (lock) {
            current = connection;
        }
        if (current != null) {
            current.checkTimeout();
        }
    }

    private void setId(String stream, Followed entry, String id) {
        synchronized (lock) {
            // May have been removed (and added again) in the meantime
            if (followed.get(stream) != entry) {
                return;
            }
            if (StringUtil.isNullOrEmpty(id)) {
                LOGGER.warning(LOG_PREFIX + "No channel id for " + stream);
                entry.isIdRequested = false;
                return;
            }
            entry.channelId = id;
            subscribeIfPossible(entry);
        }
    }

    /**
     * Must be called while holding the lock.
     */
    private void connectIfNecessary() {
        if (!isEnabled || connection != null || followed.isEmpty()) {
            return;
        }
        // A connection stays closed after disconnecting, so always use a new one
        currentHandler = new Handler();
        connection = connectionFactory.apply(currentHandler);
        connection.init();
    }

    /**
     * Must be called while holding the lock.
     */
    private void closeConnection() {
        if (connection != null) {
            connection.disconnect();
        }
        connection = null;
        currentHandler = null;
        resetSubscriptions();
    }

    /**
     * Must be called while holding the lock.
     */
    private void resetSubscriptions() {
        isReady = false;
        for (Followed entry : followed.values()) {
            entry.requestId = null;
            entry.subscriptionId = null;
            entry.isAccepted = false;
        }
    }

    /**
     * Must be called while holding the lock.
     */
    private void subscribeIfPossible(Followed entry) {
        if (!isReady || entry.channelId == null || entry.subscriptionId != null) {
            return;
        }
        entry.requestId = UUID.randomUUID().toString();
        entry.subscriptionId = UUID.randomUUID().toString();
        JSONObject pubsub = new JSONObject();
        pubsub.put("topic", TOPIC_PREFIX + entry.channelId);
        JSONObject subscribe = new JSONObject();
        subscribe.put("id", entry.subscriptionId);
        subscribe.put("type", "pubsub");
        subscribe.put("pubsub", pubsub);
        send(entry.requestId, "subscribe", subscribe);
    }

    /**
     * Must be called while holding the lock.
     */
    private void send(String id, String type, JSONObject content) {
        JSONObject message = new JSONObject();
        message.put("type", type);
        message.put("id", id);
        message.put(type, content);
        message.put("timestamp", Instant.now().toString());
        connection.sendMessage(message.toJSONString());
    }

    private void received(Handler source, String text) {
        JSONObject message;
        try {
            if (!(new JSONParser().parse(text) instanceof JSONObject parsed)) {
                return;
            }
            message = parsed;
        }
        catch (ParseException ex) {
            // The message may contain text from users, so only log the position
            LOGGER.warning(LOG_PREFIX + "Invalid message (position " + ex.getPosition() + ")");
            return;
        }
        String type = JSONUtil.getString(message, "type", "");
        JSONObject content = message.get(type) instanceof JSONObject c ? c : new JSONObject();
        if (type.equals("notification")) {
            receivedNotification(source, content);
            return;
        }
        synchronized (lock) {
            if (source != currentHandler) {
                return;
            }
            switch (type) {
                case "welcome" -> {
                    connection.setConnectionTimeout(
                            JSONUtil.getInteger(content, "keepaliveSec", DEFAULT_KEEPALIVE_SECONDS) * 2);
                    resetSubscriptions();
                    isReady = true;
                    followed.values().forEach(this::subscribeIfPossible);
                }
                case "subscribeResponse" ->
                    receivedSubscribeResponse(JSONUtil.getString(message, "parentId"), content);
                case "subscriptionRevocation" ->
                    receivedRevocation(content);
                case "reconnect" ->
                    connection.reconnect();
            }
        }
    }

    private void receivedNotification(Handler source, JSONObject content) {
        RewardRedemption redemption = RewardRedemption.decode(JSONUtil.getString(content, "pubsub"));
        if (redemption == null) {
            return;
        }
        String stream;
        synchronized (lock) {
            if (source != currentHandler) {
                return;
            }
            stream = getStreamByChannelId(redemption.channelId());
            if (stream == null || !seenRedemptions.add(redemption.id())) {
                return;
            }
            if (seenRedemptions.size() > MAX_SEEN_REDEMPTIONS) {
                seenRedemptions.remove(seenRedemptions.iterator().next());
            }
        }
        listener.onRedemption(stream, redemption);
    }

    /**
     * Must be called while holding the lock.
     */
    private void receivedSubscribeResponse(String requestId, JSONObject response) {
        String result = JSONUtil.getString(response, "result");
        for (Map.Entry<String, Followed> entry : followed.entrySet()) {
            if (requestId != null && requestId.equals(entry.getValue().requestId)) {
                if ("ok".equals(result)) {
                    entry.getValue().isAccepted = true;
                }
                else {
                    LOGGER.warning(String.format("%sFailed to follow %s: %s (%s)",
                            LOG_PREFIX, entry.getKey(), result, response.get("errorCode")));
                }
            }
        }
    }

    /**
     * Must be called while holding the lock.
     */
    private void receivedRevocation(JSONObject revocation) {
        Object subscriptionId = JSONUtil.getOrEmpty(revocation, "subscription").get("id");
        String stream = null;
        for (Map.Entry<String, Followed> entry : followed.entrySet()) {
            if (subscriptionId != null && subscriptionId.equals(entry.getValue().subscriptionId)) {
                entry.getValue().isAccepted = false;
                stream = entry.getKey();
            }
        }
        LOGGER.warning(LOG_PREFIX + "Subscription revoked for " + stream + ": " + revocation);
    }

    /**
     * Must be called while holding the lock.
     */
    private String getStreamByChannelId(String channelId) {
        for (Map.Entry<String, Followed> entry : followed.entrySet()) {
            if (channelId.equals(entry.getValue().channelId)) {
                return entry.getKey();
            }
        }
        return null;
    }

    /**
     * The state of a channel, guarded by the lock.
     */
    private static class Followed {

        private boolean isIdRequested;
        private String channelId;
        private String requestId;
        /**
         * Null if not requested yet on the current connection. Kept if the
         * request failed, so that it's only tried again after reconnecting.
         */
        private String subscriptionId;
        private boolean isAccepted;

    }

    /**
     * Belongs to a single connection, so that late messages of a connection
     * that was already replaced can be recognized.
     */
    private class Handler implements MessageHandler {

        @Override
        public void handleReceived(String text) {
            received(this, text);
        }

        @Override
        public void handleSent(String text) {
        }

        @Override
        public void handleConnect(JWSClient c) {
        }

        @Override
        public void handleDisconnect(int code) {
            synchronized (lock) {
                if (this == currentHandler) {
                    resetSubscriptions();
                }
            }
        }

    }

}
