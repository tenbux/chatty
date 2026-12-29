
package chatty.util.api.pointsfeed;

import chatty.util.api.eventsub.Connection;
import chatty.util.jws.MessageHandler;
import org.json.simple.JSONObject;
import org.json.simple.JSONValue;
import org.junit.After;
import org.junit.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PointsFeedTest {

    private static final String WELCOME = "{\"type\":\"welcome\",\"welcome\":{\"keepaliveSec\":15}}";
    private static final String TOPIC_100 = "community-points-channel-v1.100";
    private static final String TOPIC_101 = "community-points-channel-v1.101";

    private final Map<String, String> knownIds = new HashMap<>(Map.of("channel", "100", "other", "101"));
    private final Map<String, Consumer<String>> pendingIds = new HashMap<>();
    private final List<FakeConnection> connections = new ArrayList<>();
    private final List<String> redemptions = new ArrayList<>();
    private PointsFeed feed;

    @After
    public void cleanUp() {
        if (feed != null) {
            feed.disconnect();
        }
    }

    @Test
    public void test_listen_afterWelcome_subscribesTopic() {
        createFeed(true);
        feed.listen("channel");
        latest().receive(WELCOME);
        feed.listen("other");

        assertEquals(List.of(TOPIC_100, TOPIC_101), latest().subscribedTopics());
        assertEquals(1, connections.size());
    }

    @Test
    public void test_welcome_setsTimeoutFromKeepalive() {
        createFeed(true);
        feed.listen("channel");
        latest().receive("{\"type\":\"welcome\",\"welcome\":{\"keepaliveSec\":20}}");
        assertEquals(40, latest().timeout);

        latest().receive("{\"type\":\"welcome\"}");
        assertEquals(30, latest().timeout);
    }

    @Test
    public void test_listen_sameStreamTwice_subscribesOnce() {
        createFeed(true);
        feed.listen("channel");
        feed.listen("channel");
        latest().receive(WELCOME);
        feed.listen("channel");

        assertEquals(List.of(TOPIC_100), latest().subscribedTopics());
    }

    @Test
    public void test_listen_null_isIgnored() {
        createFeed(true);
        feed.listen(null);
        feed.listen("");
        feed.unlisten(null);
        feed.unlisten("");

        assertEquals(0, connections.size());
    }

    @Test
    public void test_welcome_afterReconnect_subscribesAllAgainOnce() {
        createFeed(true);
        feed.listen("channel");
        feed.listen("other");
        latest().receive(WELCOME);
        latest().sent.clear();
        latest().handler.handleDisconnect(1006);
        latest().receive(WELCOME);

        List<String> topics = latest().subscribedTopics();
        assertEquals(2, topics.size());
        assertTrue(topics.containsAll(List.of(TOPIC_100, TOPIC_101)));
    }

    @Test
    public void test_listen_idArrivesWhileDisconnected_subscribesOnWelcome() {
        createFeed(true);
        feed.listen("late");
        latest().receive(WELCOME);
        latest().handler.handleDisconnect(1006);
        pendingIds.get("late").accept("100");
        assertEquals(List.of(), latest().subscribedTopics());

        latest().receive(WELCOME);
        assertEquals(List.of(TOPIC_100), latest().subscribedTopics());
    }

    @Test
    public void test_unlisten_beforeIdKnown_neverSubscribes() {
        createFeed(true);
        feed.listen("late");
        latest().receive(WELCOME);
        feed.unlisten("late");
        pendingIds.get("late").accept("100");
        latest().receive(WELCOME);

        assertEquals(List.of(), latest().subscribedTopics());
    }

    @Test
    public void test_unlisten_sendsSubscriptionId() {
        createFeed(true);
        feed.listen("channel");
        latest().receive(WELCOME);
        Object subscriptionId = child(latest().sent.get(0), "subscribe").get("id");
        feed.unlisten("channel");

        JSONObject message = latest().sent.get(1);
        assertEquals("unsubscribe", message.get("type"));
        assertEquals(subscriptionId, child(message, "unsubscribe").get("id"));
    }

    @Test
    public void test_unlisten_dropsLaterRedemptions() {
        createFeed(true);
        feed.listen("channel");
        latest().receive(WELCOME);
        latest().receive(notification("r1", "100"));
        feed.unlisten("channel");
        latest().receive(notification("r2", "100"));

        assertEquals(List.of("channel r1"), redemptions);
    }

    @Test
    public void test_notification_sameRedemptionTwice_reportedOnce() {
        createFeed(true);
        feed.listen("channel");
        latest().receive(WELCOME);
        latest().receive(notification("r1", "100"));
        latest().receive(notification("r1", "100"));
        latest().receive(notification("r2", "100"));

        assertEquals(List.of("channel r1", "channel r2"), redemptions);
    }

    @Test
    public void test_received_malformedThenValid_reportsValid() {
        createFeed(true);
        feed.listen("channel");
        latest().receive(WELCOME);
        for (String text : List.of("not json", "{}", "[]", "{\"type\":\"unknown\"}",
                "{\"type\":\"notification\"}", "{\"type\":\"notification\",\"notification\":{}}",
                "{\"type\":\"subscribeResponse\"}", "{\"type\":\"subscriptionRevocation\"}")) {
            latest().receive(text);
        }
        latest().receive(notification("r1", "100"));

        assertEquals(List.of("channel r1"), redemptions);
    }

    @Test
    public void test_received_reconnect_reconnects() {
        createFeed(true);
        feed.listen("channel");
        latest().receive("{\"type\":\"reconnect\"}");

        assertEquals(1, latest().reconnects);
    }

    @Test
    public void test_disabled_doesNotConnect() {
        createFeed(false);
        feed.listen("channel");

        assertEquals(0, connections.size());
    }

    @Test
    public void test_setEnabled_connectsAndSubscribesRemembered() {
        createFeed(false);
        feed.listen("channel");
        feed.setEnabled(true);
        feed.setEnabled(true);
        latest().receive(WELCOME);

        assertEquals(1, connections.size());
        assertEquals(List.of(TOPIC_100), latest().subscribedTopics());
    }

    @Test
    public void test_setEnabled_offAndOn_usesNewConnectionAndIgnoresOld() {
        createFeed(true);
        feed.listen("channel");
        FakeConnection old = latest();
        old.receive(WELCOME);
        feed.setEnabled(false);
        assertEquals(1, old.disconnects);
        feed.setEnabled(true);
        old.receive(WELCOME);
        old.receive(notification("r1", "100"));

        assertEquals(2, connections.size());
        assertEquals(List.of(), latest().subscribedTopics());
        assertEquals(List.of(), redemptions);

        latest().receive(WELCOME);
        assertEquals(List.of(TOPIC_100), latest().subscribedTopics());
    }

    private void createFeed(boolean isEnabled) {
        feed = new PointsFeed((stream, result) -> {
            if (knownIds.containsKey(stream)) {
                result.accept(knownIds.get(stream));
            }
            else {
                pendingIds.put(stream, result);
            }
        }, (stream, redemption) -> redemptions.add(stream + " " + redemption.id()), isEnabled, handler -> {
            FakeConnection connection = new FakeConnection(handler);
            connections.add(connection);
            return connection;
        });
    }

    private FakeConnection latest() {
        return connections.get(connections.size() - 1);
    }

    private static String notification(String redemptionId, String channelId) {
        String redemption = "{\"type\":\"reward-redeemed\",\"data\":{\"redemption\":{\"id\":\"" + redemptionId
                + "\",\"channel_id\":\"" + channelId + "\",\"user\":{\"id\":\"200\",\"login\":\"someuser\"},"
                + "\"reward\":{\"id\":\"w1\",\"title\":\"Login\",\"cost\":5}}}}";
        return "{\"type\":\"notification\",\"notification\":{\"pubsub\":"
                + JSONValue.toJSONString(redemption) + "}}";
    }

    private static JSONObject child(JSONObject parent, String key) {
        return (JSONObject) parent.get(key);
    }

    /**
     * Records what would be sent, without opening a socket.
     */
    private static class FakeConnection extends Connection {

        final MessageHandler handler;
        final List<JSONObject> sent = new ArrayList<>();
        int timeout;
        int reconnects;
        int disconnects;

        FakeConnection(MessageHandler handler) {
            super(URI.create("wss://test.invalid/"), handler, 0);
            this.handler = handler;
        }

        void receive(String text) {
            handler.handleReceived(text);
        }

        List<String> subscribedTopics() {
            List<String> result = new ArrayList<>();
            for (JSONObject message : sent) {
                if ("subscribe".equals(message.get("type"))) {
                    result.add((String) child(child(message, "subscribe"), "pubsub").get("topic"));
                }
            }
            return result;
        }

        @Override
        public void init() {
        }

        @Override
        public void sendMessage(String message) {
            sent.add((JSONObject) JSONValue.parse(message));
        }

        @Override
        public void setConnectionTimeout(int seconds) {
            timeout = seconds;
        }

        @Override
        public void reconnect() {
            reconnects++;
        }

        @Override
        public void disconnect() {
            disconnects++;
        }

    }

}
