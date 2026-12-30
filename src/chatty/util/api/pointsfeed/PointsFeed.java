
package chatty.util.api.pointsfeed;

import chatty.util.JSONUtil;
import chatty.util.StringUtil;
import chatty.util.api.eventsub.Connection;
import chatty.util.jws.JWSClient;
import chatty.util.jws.MessageHandler;
import java.net.URI;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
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
 * Receives channel point redemptions and ad starts of any channel from the
 * connection the Twitch website uses. This is not an official API, so it may
 * stop working at any time. It connects anonymously, no login is sent.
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
    private static final int DEFAULT_KEEPALIVE_SECONDS = 15;
    private static final int TIMEOUT_CHECK_MILLIS = 5000;
    private static final int MAX_SEEN_REDEMPTIONS = 500;

    /**
     * What can be received for a channel.
     */
    public enum Topic {

        REDEEMS("community-points-channel-v1."),
        ADS("video-playback-by-id.");

        private final String prefix;

        Topic(String prefix) {
            this.prefix = prefix;
        }
    }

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

        /**
         * Called when an ad break starts in a followed channel, from the
         * connection thread. A message that is received again is only reported
         * once if it contains the server time.
         */
        void onAdStarted(String stream, AdStart ad);
    }

    private final IdLookup ids;
    private final Listener listener;
    private final Function<MessageHandler, Connection> connectionFactory;
    private final Timer timeoutTimer = new Timer("PointsFeedTimeout", true);

    private final Object lock = new Object();
    // All of the following must only be accessed while holding the lock
    private final Map<String, Followed> followed = new HashMap<>();
    private final Set<String> seenRedemptions = new LinkedHashSet<>();
    private final Set<Topic> enabled = EnumSet.noneOf(Topic.class);
    private boolean isReady;
    private Connection connection;
    private Handler currentHandler;

    /**
     * @param ids
     * @param listener
     * @param enabled The topics to connect for once a channel is followed
     */
    public PointsFeed(IdLookup ids, Listener listener, Set<Topic> enabled) {
        this(ids, listener, enabled, handler -> {
            Connection connection = new Connection(SERVER, handler, 0);
            connection.setDebugPrefix(LOG_PREFIX);
            return connection;
        });
    }

    PointsFeed(IdLookup ids, Listener listener, Set<Topic> enabled,
            Function<MessageHandler, Connection> connectionFactory) {
        this.ids = ids;
        this.listener = listener;
        this.enabled.addAll(enabled);
        this.connectionFactory = connectionFactory;
        timeoutTimer.schedule(new TimerTask() {

            @Override
            public void run() {
                checkTimeout();
            }
        }, TIMEOUT_CHECK_MILLIS, TIMEOUT_CHECK_MILLIS);
    }

    /**
     * Follow a topic of a channel. Does nothing if already followed, except
     * trying again if the channel id couldn't be found before.
     *
     * @param stream The channel name, ignored if null or empty
     * @param topic
     */
    public void listen(String stream, Topic topic) {
        if (StringUtil.isNullOrEmpty(stream)) {
            return;
        }
        Followed entry;
        synchronized (lock) {
            entry = followed.computeIfAbsent(stream, s -> new Followed());
            entry.subscriptions.computeIfAbsent(topic, t -> new Subscription());
            connectIfNecessary();
            subscribeIfPossible(entry);
            if (entry.isIdRequested) {
                return;
            }
            entry.isIdRequested = true;
        }
        ids.request(stream, id -> setId(stream, entry, id));
    }

    /**
     * Stop following a topic of a channel.
     *
     * @param stream The channel name, ignored if null or empty
     * @param topic
     */
    public void unlisten(String stream, Topic topic) {
        synchronized (lock) {
            Followed entry = followed.get(stream);
            if (entry == null) {
                return;
            }
            Subscription subscription = entry.subscriptions.remove(topic);
            if (subscription != null) {
                unsubscribe(subscription);
            }
            if (entry.subscriptions.isEmpty()) {
                followed.remove(stream);
            }
        }
    }

    /**
     * Stop following all topics of a channel.
     *
     * @param stream The channel name, ignored if null or empty
     */
    public void unlisten(String stream) {
        for (Topic topic : Topic.values()) {
            unlisten(stream, topic);
        }
    }

    /**
     * What has to be received for the features that are turned on.
     *
     * @param redeems Whether to show redeems in chat
     * @param adMessage Whether to show ad starts in chat
     * @param activityFeed Whether the activity feed is available
     * @param nextAd Whether to show the next ad
     * @return The needed topics, empty if none
     */
    public static Set<Topic> getEnabledTopics(boolean redeems, boolean adMessage,
            boolean activityFeed, boolean nextAd) {
        Set<Topic> result = EnumSet.noneOf(Topic.class);
        if (redeems) {
            result.add(Topic.REDEEMS);
        }
        if (adMessage || activityFeed || nextAd) {
            result.add(Topic.ADS);
        }
        return result;
    }

    /**
     * Turn a topic on or off for all channels. Disconnects if all are off.
     * Followed channels are remembered while a topic is off.
     *
     * @param topic
     * @param isEnabled
     */
    public void setEnabled(Topic topic, boolean isEnabled) {
        synchronized (lock) {
            if (isEnabled) {
                enabled.add(topic);
                connectIfNecessary();
                followed.values().forEach(this::subscribeIfPossible);
                return;
            }
            enabled.remove(topic);
            if (enabled.isEmpty()) {
                closeConnection();
                return;
            }
            for (Followed entry : followed.values()) {
                Subscription subscription = entry.subscriptions.get(topic);
                if (subscription != null) {
                    unsubscribe(subscription);
                }
            }
        }
    }

    /**
     * Disconnect for good, for when the program is closed.
     */
    public void disconnect() {
        timeoutTimer.cancel();
        synchronized (lock) {
            enabled.clear();
            closeConnection();
        }
    }

    /**
     * @return A textual representation of the current state
     */
    public String getStatus() {
        synchronized (lock) {
            if (enabled.isEmpty()) {
                return "Disabled.";
            }
            return String.format("Redeems: %s Ads: %s %s",
                    getTopicStatus(Topic.REDEEMS),
                    getTopicStatus(Topic.ADS),
                    connection == null ? "Not connected." : connection.getStatus());
        }
    }

    /**
     * Must be called while holding the lock.
     */
    private String getTopicStatus(Topic topic) {
        int accepted = 0;
        int wanted = 0;
        for (Followed entry : followed.values()) {
            if (isWanted(entry, topic)) {
                wanted++;
                if (entry.subscriptions.get(topic).isAccepted) {
                    accepted++;
                }
            }
        }
        return accepted + "/" + wanted;
    }

    /**
     * Must be called while holding the lock.
     */
    private boolean isWanted(Followed entry, Topic topic) {
        return enabled.contains(topic) && entry.subscriptions.containsKey(topic);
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
        if (connection != null
                || followed.values().stream().noneMatch(e -> enabled.stream().anyMatch(t -> isWanted(e, t)))) {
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
            entry.subscriptions.values().forEach(Subscription::reset);
        }
    }

    /**
     * Must be called while holding the lock.
     */
    private void subscribeIfPossible(Followed entry) {
        if (!isReady || entry.channelId == null) {
            return;
        }
        entry.subscriptions.forEach((topic, subscription) -> {
            if (enabled.contains(topic) && subscription.id == null) {
                subscribe(subscription, topic.prefix + entry.channelId);
            }
        });
    }

    /**
     * Must be called while holding the lock.
     */
    private void subscribe(Subscription subscription, String topic) {
        subscription.requestId = UUID.randomUUID().toString();
        subscription.id = UUID.randomUUID().toString();
        JSONObject pubsub = new JSONObject();
        pubsub.put("topic", topic);
        JSONObject subscribe = new JSONObject();
        subscribe.put("id", subscription.id);
        subscribe.put("type", "pubsub");
        subscribe.put("pubsub", pubsub);
        send(subscription.requestId, "subscribe", subscribe);
    }

    /**
     * Must be called while holding the lock.
     */
    private void unsubscribe(Subscription subscription) {
        if (subscription.id != null) {
            JSONObject unsubscribe = new JSONObject();
            unsubscribe.put("id", subscription.id);
            send(UUID.randomUUID().toString(), "unsubscribe", unsubscribe);
            subscription.reset();
        }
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
        String pubsub = JSONUtil.getString(content, "pubsub");
        Object subscriptionId = JSONUtil.getOrEmpty(content, "subscription").get("id");
        boolean isAdTopic;
        synchronized (lock) {
            isAdTopic = getStreamByAdSubscription(subscriptionId) != null;
        }
        if (isAdTopic) {
            receivedAdTopic(source, subscriptionId, pubsub);
        }
        else {
            receivedRedeemTopic(source, pubsub);
        }
    }

    private void receivedAdTopic(Handler source, Object subscriptionId, String pubsub) {
        AdStart ad = AdStart.decode(pubsub);
        if (ad == null) {
            return;
        }
        String stream;
        synchronized (lock) {
            // The message itself doesn't contain the channel
            stream = getStreamByAdSubscription(subscriptionId);
            if (source != currentHandler || stream == null) {
                return;
            }
            Followed entry = followed.get(stream);
            if (ad.serverTime() != null) {
                if (ad.serverTime().equals(entry.lastAdTime)) {
                    return;
                }
                entry.lastAdTime = ad.serverTime();
            }
        }
        listener.onAdStarted(stream, ad);
    }

    private void receivedRedeemTopic(Handler source, String pubsub) {
        RewardRedemption redemption = RewardRedemption.decode(pubsub);
        if (redemption == null) {
            return;
        }
        String stream;
        synchronized (lock) {
            if (source != currentHandler) {
                return;
            }
            stream = getStreamForRedemption(redemption.channelId());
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
            entry.getValue().subscriptions.forEach((topic, subscription) -> {
                if (requestId == null || !requestId.equals(subscription.requestId)) {
                    return;
                }
                if ("ok".equals(result)) {
                    subscription.isAccepted = true;
                }
                else {
                    LOGGER.warning(String.format("%sFailed to follow %s of %s: %s (%s)",
                            LOG_PREFIX, topic, entry.getKey(), result, response.get("errorCode")));
                }
            });
        }
    }

    /**
     * Must be called while holding the lock.
     */
    private void receivedRevocation(JSONObject revocation) {
        Object subscriptionId = JSONUtil.getOrEmpty(revocation, "subscription").get("id");
        String stream = null;
        for (Map.Entry<String, Followed> entry : followed.entrySet()) {
            for (Subscription subscription : entry.getValue().subscriptions.values()) {
                if (subscriptionId != null && subscriptionId.equals(subscription.id)) {
                    subscription.isAccepted = false;
                    stream = entry.getKey();
                }
            }
        }
        LOGGER.warning(LOG_PREFIX + "Subscription revoked for " + stream + ": " + revocation);
    }

    /**
     * Must be called while holding the lock.
     */
    private String getStreamForRedemption(String channelId) {
        for (Map.Entry<String, Followed> entry : followed.entrySet()) {
            if (channelId.equals(entry.getValue().channelId) && isWanted(entry.getValue(), Topic.REDEEMS)) {
                return entry.getKey();
            }
        }
        return null;
    }

    /**
     * Must be called while holding the lock.
     */
    private String getStreamByAdSubscription(Object subscriptionId) {
        for (Map.Entry<String, Followed> entry : followed.entrySet()) {
            Subscription ads = entry.getValue().subscriptions.get(Topic.ADS);
            if (ads != null && ads.id != null && ads.id.equals(subscriptionId)) {
                return entry.getKey();
            }
        }
        return null;
    }

    /**
     * The state of a channel, guarded by the lock.
     */
    private static class Followed {

        /**
         * Contains the followed topics, including those that are turned off.
         */
        private final Map<Topic, Subscription> subscriptions = new EnumMap<>(Topic.class);
        private boolean isIdRequested;
        private String channelId;
        private String lastAdTime;

    }

    /**
     * The state of a topic of a channel, guarded by the lock.
     */
    private static class Subscription {

        private String requestId;
        /**
         * Null if not requested yet on the current connection. Kept if the
         * request failed, so that it's only tried again after reconnecting.
         */
        private String id;
        private boolean isAccepted;

        private void reset() {
            requestId = null;
            id = null;
            isAccepted = false;
        }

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
