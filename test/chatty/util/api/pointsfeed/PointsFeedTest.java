
package chatty.util.api.pointsfeed;

import chatty.util.api.eventsub.Connection;
import chatty.util.api.pointsfeed.PointsFeed.Topic;
import chatty.util.jws.MessageHandler;
import org.json.simple.JSONObject;
import org.json.simple.JSONValue;
import org.junit.After;
import org.junit.Test;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class PointsFeedTest {

    private static final String WELCOME = "{\"type\":\"welcome\",\"welcome\":{\"keepaliveSec\":15}}";
    private static final String TOPIC_100 = "community-points-channel-v1.100";
    private static final String TOPIC_101 = "community-points-channel-v1.101";
    private static final String ADS_100 = "video-playback-by-id.100";
    private static final String ADS_101 = "video-playback-by-id.101";

    private final Map<String, String> knownIds = new HashMap<>(Map.of("channel", "100", "other", "101"));
    private final Map<String, Consumer<String>> pendingIds = new HashMap<>();
    private final List<FakeConnection> connections = new ArrayList<>();
    private final List<String> redemptions = new ArrayList<>();
    private final List<String> ads = new ArrayList<>();
    private int idRequests;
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
        feed.listen("channel", Topic.REDEEMS);
        latest().receive(WELCOME);
        feed.listen("other", Topic.REDEEMS);

        assertEquals(List.of(TOPIC_100, TOPIC_101), latest().subscribedTopics());
        assertEquals(1, connections.size());
    }

    @Test
    public void test_welcome_setsTimeoutFromKeepalive() {
        createFeed(true);
        feed.listen("channel", Topic.REDEEMS);
        latest().receive("{\"type\":\"welcome\",\"welcome\":{\"keepaliveSec\":20}}");
        assertEquals(40, latest().timeout);

        latest().receive("{\"type\":\"welcome\"}");
        assertEquals(30, latest().timeout);
    }

    @Test
    public void test_listen_sameStreamTwice_subscribesOnce() {
        createFeed(true);
        feed.listen("channel", Topic.REDEEMS);
        feed.listen("channel", Topic.REDEEMS);
        latest().receive(WELCOME);
        feed.listen("channel", Topic.REDEEMS);

        assertEquals(List.of(TOPIC_100), latest().subscribedTopics());
    }

    @Test
    public void test_listen_null_isIgnored() {
        createFeed(true);
        feed.listen(null, Topic.REDEEMS);
        feed.listen("", Topic.REDEEMS);
        feed.unlisten(null, Topic.REDEEMS);
        feed.unlisten("", Topic.REDEEMS);

        assertEquals(0, connections.size());
    }

    @Test
    public void test_welcome_afterReconnect_subscribesAllAgainOnce() {
        createFeed(true);
        feed.listen("channel", Topic.REDEEMS);
        feed.listen("other", Topic.REDEEMS);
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
        feed.listen("late", Topic.REDEEMS);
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
        feed.listen("late", Topic.REDEEMS);
        latest().receive(WELCOME);
        feed.unlisten("late", Topic.REDEEMS);
        pendingIds.get("late").accept("100");
        latest().receive(WELCOME);

        assertEquals(List.of(), latest().subscribedTopics());
    }

    @Test
    public void test_unlisten_sendsSubscriptionId() {
        createFeed(true);
        feed.listen("channel", Topic.REDEEMS);
        latest().receive(WELCOME);
        Object subscriptionId = child(latest().sent.get(0), "subscribe").get("id");
        feed.unlisten("channel", Topic.REDEEMS);

        JSONObject message = latest().sent.get(1);
        assertEquals("unsubscribe", message.get("type"));
        assertEquals(subscriptionId, child(message, "unsubscribe").get("id"));
    }

    @Test
    public void test_unlisten_dropsLaterRedemptions() {
        createFeed(true);
        feed.listen("channel", Topic.REDEEMS);
        latest().receive(WELCOME);
        latest().receive(notification("r1", "100"));
        feed.unlisten("channel", Topic.REDEEMS);
        latest().receive(notification("r2", "100"));

        assertEquals(List.of("channel r1"), redemptions);
    }

    @Test
    public void test_notification_sameRedemptionTwice_reportedOnce() {
        createFeed(true);
        feed.listen("channel", Topic.REDEEMS);
        latest().receive(WELCOME);
        latest().receive(notification("r1", "100"));
        latest().receive(notification("r1", "100"));
        latest().receive(notification("r2", "100"));

        assertEquals(List.of("channel r1", "channel r2"), redemptions);
    }

    @Test
    public void test_received_malformedThenValid_reportsValid() {
        createFeed(true);
        feed.listen("channel", Topic.REDEEMS);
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
        feed.listen("channel", Topic.REDEEMS);
        latest().receive("{\"type\":\"reconnect\"}");

        assertEquals(1, latest().reconnects);
    }

    @Test
    public void test_disabled_doesNotConnect() {
        createFeed(false);
        feed.listen("channel", Topic.REDEEMS);

        assertEquals(0, connections.size());
    }

    @Test
    public void test_setEnabled_connectsAndSubscribesRemembered() {
        createFeed(false);
        feed.listen("channel", Topic.REDEEMS);
        feed.setEnabled(Topic.REDEEMS, true);
        feed.setEnabled(Topic.REDEEMS, true);
        latest().receive(WELCOME);

        assertEquals(1, connections.size());
        assertEquals(List.of(TOPIC_100), latest().subscribedTopics());
    }

    @Test
    public void test_setEnabled_offAndOn_usesNewConnectionAndIgnoresOld() {
        createFeed(true);
        feed.listen("channel", Topic.REDEEMS);
        FakeConnection old = latest();
        old.receive(WELCOME);
        feed.setEnabled(Topic.REDEEMS, false);
        assertEquals(1, old.disconnects);
        feed.setEnabled(Topic.REDEEMS, true);
        old.receive(WELCOME);
        old.receive(notification("r1", "100"));

        assertEquals(2, connections.size());
        assertEquals(List.of(), latest().subscribedTopics());
        assertEquals(List.of(), redemptions);

        latest().receive(WELCOME);
        assertEquals(List.of(TOPIC_100), latest().subscribedTopics());
    }

    @Test
    public void test_listen_bothTopics_requestsIdOnceAndSubscribesBoth() {
        createFeed(Topic.REDEEMS, Topic.ADS);
        feed.listen("other", Topic.ADS);
        latest().receive(WELCOME);
        latest().sent.clear();
        idRequests = 0;
        feed.listen("channel", Topic.ADS);
        feed.listen("channel", Topic.REDEEMS);
        feed.listen("channel", Topic.ADS);

        assertEquals(1, idRequests);
        assertEquals(List.of(ADS_100, TOPIC_100), latest().subscribedTopics());
    }

    @Test
    public void test_ad_reportsChannelOfSubscription() {
        createFeed(Topic.ADS);
        feed.listen("channel", Topic.ADS);
        feed.listen("other", Topic.ADS);
        latest().receive(WELCOME);
        latest().receive(ad(ADS_101, 1, 120));
        latest().receive(ad(ADS_100, 2, 30));

        assertEquals(List.of("other 120", "channel 30"), ads);
        assertEquals(List.of(), redemptions);
    }

    @Test
    public void test_ad_sameServerTimeTwice_reportedOnce() {
        createFeed(Topic.ADS);
        feed.listen("channel", Topic.ADS);
        latest().receive(WELCOME);
        latest().receive(ad(ADS_100, 1, 120));
        latest().receive(ad(ADS_100, 1, 120));
        latest().receive(ad(ADS_100, 2, 60));

        assertEquals(List.of("channel 120", "channel 60"), ads);
    }

    @Test
    public void test_ad_withoutServerTime_isReportedAndKeepsLastTime() {
        createFeed(Topic.ADS);
        feed.listen("channel", Topic.ADS);
        latest().receive(WELCOME);
        String withoutTime = ad(ADS_100, 1, 30).replace("\\\"server_time\\\":1.5,", "");
        assertFalse(withoutTime.contains("server_time"));
        latest().receive(ad(ADS_100, 1, 120));
        latest().receive(withoutTime);
        latest().receive(withoutTime);
        latest().receive(ad(ADS_100, 1, 120));

        assertEquals(List.of("channel 120", "channel 30", "channel 30"), ads);
    }

    @Test
    public void test_ad_sameServerTimeInOtherChannel_isReported() {
        createFeed(Topic.ADS);
        feed.listen("channel", Topic.ADS);
        feed.listen("other", Topic.ADS);
        latest().receive(WELCOME);
        latest().receive(ad(ADS_100, 1, 120));
        latest().receive(ad(ADS_101, 1, 120));

        assertEquals(List.of("channel 120", "other 120"), ads);
    }

    @Test
    public void test_ad_unknownSubscription_isIgnored() {
        createFeed(Topic.ADS);
        feed.listen("channel", Topic.ADS);
        latest().receive(WELCOME);
        latest().receive(adForSubscription("unknown", 1, 120));
        latest().receive(ad(ADS_100, 2, 60));

        assertEquals(List.of("channel 60"), ads);
    }

    @Test
    public void test_ad_afterReconnect_usesNewSubscription() {
        createFeed(Topic.REDEEMS, Topic.ADS);
        feed.listen("channel", Topic.ADS);
        feed.listen("channel", Topic.REDEEMS);
        latest().receive(WELCOME);
        String oldAd = ad(ADS_100, 1, 120);
        latest().sent.clear();
        latest().handler.handleDisconnect(1006);
        latest().receive(WELCOME);
        latest().receive(oldAd);
        latest().receive(ad(ADS_100, 2, 60));

        assertEquals(List.of(TOPIC_100, ADS_100), latest().subscribedTopics().stream().sorted().toList());
        assertEquals(List.of("channel 60"), ads);
    }

    @Test
    public void test_onlyAdsEnabled_subscribesOnlyAds() {
        createFeed(Topic.ADS);
        feed.listen("channel", Topic.REDEEMS);
        assertEquals(0, connections.size());
        feed.listen("channel", Topic.ADS);
        latest().receive(WELCOME);

        assertEquals(List.of(ADS_100), latest().subscribedTopics());
    }

    @Test
    public void test_setEnabled_oneOfTwoOff_unsubscribesAndKeepsConnection() {
        createFeed(Topic.REDEEMS, Topic.ADS);
        feed.listen("channel", Topic.REDEEMS);
        feed.listen("channel", Topic.ADS);
        latest().receive(WELCOME);
        Object redeems = subscriptionId(TOPIC_100);
        feed.setEnabled(Topic.REDEEMS, false);
        latest().receive(notification("r1", "100"));
        latest().receive(ad(ADS_100, 1, 120));

        assertEquals(List.of(redeems), latest().unsubscribedIds());
        assertEquals(0, latest().disconnects);
        assertEquals(List.of(), redemptions);
        assertEquals(List.of("channel 120"), ads);
    }

    @Test
    public void test_setEnabled_secondTopicOnExistingConnection_subscribesFollowed() {
        createFeed(Topic.ADS);
        feed.listen("channel", Topic.REDEEMS);
        feed.listen("channel", Topic.ADS);
        latest().receive(WELCOME);
        feed.setEnabled(Topic.REDEEMS, true);
        assertEquals(List.of(ADS_100, TOPIC_100), latest().subscribedTopics());

        feed.setEnabled(Topic.REDEEMS, false);
        feed.setEnabled(Topic.REDEEMS, true);
        assertEquals(List.of(ADS_100, TOPIC_100, TOPIC_100), latest().subscribedTopics());
        assertEquals(1, connections.size());
    }

    @Test
    public void test_setEnabled_bothOff_disconnects() {
        createFeed(Topic.REDEEMS, Topic.ADS);
        feed.listen("channel", Topic.REDEEMS);
        feed.listen("channel", Topic.ADS);
        feed.setEnabled(Topic.ADS, false);
        assertEquals(0, latest().disconnects);
        feed.setEnabled(Topic.REDEEMS, false);

        assertEquals(1, latest().disconnects);
    }

    @Test
    public void test_unlisten_redeemsOnly_keepsAdsAndDropsLateRedeem() {
        createFeed(Topic.REDEEMS, Topic.ADS);
        feed.listen("channel", Topic.REDEEMS);
        feed.listen("channel", Topic.ADS);
        latest().receive(WELCOME);
        Object redeems = subscriptionId(TOPIC_100);
        feed.unlisten("channel", Topic.REDEEMS);
        latest().receive(notification("r1", "100"));
        latest().receive(ad(ADS_100, 1, 120));

        assertEquals(List.of(redeems), latest().unsubscribedIds());
        assertEquals(List.of(), redemptions);
        assertEquals(List.of("channel 120"), ads);
    }

    @Test
    public void test_unlisten_all_unsubscribesBoth() {
        createFeed(Topic.REDEEMS, Topic.ADS);
        feed.listen("channel", Topic.REDEEMS);
        feed.listen("channel", Topic.ADS);
        latest().receive(WELCOME);
        Set<Object> expected = Set.of(subscriptionId(TOPIC_100), subscriptionId(ADS_100));
        feed.unlisten("channel");

        assertEquals(2, latest().unsubscribedIds().size());
        assertEquals(expected, Set.copyOf(latest().unsubscribedIds()));
    }

    @Test
    public void test_unlisten_all_dropsLateAd() {
        createFeed(Topic.ADS);
        feed.listen("channel", Topic.ADS);
        latest().receive(WELCOME);
        latest().receive(ad(ADS_100, 1, 120));
        String lateAd = ad(ADS_100, 2, 60);
        feed.unlisten("channel");
        latest().receive(lateAd);

        assertEquals(List.of("channel 120"), ads);
    }

    @Test
    public void test_getStatus_countsAcceptedAndWantedPerTopic() {
        createFeed(Topic.REDEEMS, Topic.ADS);
        feed.listen("channel", Topic.REDEEMS);
        feed.listen("channel", Topic.ADS);
        feed.listen("other", Topic.ADS);
        latest().receive(WELCOME);
        latest().accept(ADS_100);
        latest().accept(ADS_101);
        assertTrue(feed.getStatus(), feed.getStatus().startsWith("Redeems: 0/1 Ads: 2/2 "));

        feed.setEnabled(Topic.ADS, false);
        assertTrue(feed.getStatus(), feed.getStatus().startsWith("Redeems: 0/1 Ads: 0/0 "));
    }

    private void createFeed(boolean isRedeemsEnabled) {
        createFeed(isRedeemsEnabled ? new Topic[]{Topic.REDEEMS} : new Topic[0]);
    }

    private void createFeed(Topic... enabled) {
        PointsFeed.Listener listener = new PointsFeed.Listener() {

            @Override
            public void onRedemption(String stream, RewardRedemption redemption) {
                redemptions.add(stream + " " + redemption.id());
            }

            @Override
            public void onAdStarted(String stream, AdStart ad) {
                ads.add(stream + " " + ad.seconds());
            }
        };
        feed = new PointsFeed((stream, result) -> {
            idRequests++;
            if (knownIds.containsKey(stream)) {
                result.accept(knownIds.get(stream));
            }
            else {
                pendingIds.put(stream, result);
            }
        }, listener, Set.copyOf(Arrays.asList(enabled)), handler -> {
            FakeConnection connection = new FakeConnection(handler);
            connections.add(connection);
            return connection;
        });
    }

    /**
     * An ad message as sent for the latest subscription of the given topic.
     */
    private String ad(String topic, int serverTime, int length) {
        return adForSubscription(subscriptionId(topic), serverTime, length);
    }

    private Object subscriptionId(String topic) {
        return latest().latestSubscribe(topic).get("id");
    }

    private static String adForSubscription(Object subscriptionId, int serverTime, int length) {
        String ad = "{\"type\":\"commercial\",\"server_time\":" + serverTime + ".5,\"length\":" + length
                + ",\"scheduled\":true}";
        return "{\"type\":\"notification\",\"notification\":{\"subscription\":{\"id\":\"" + subscriptionId
                + "\"},\"type\":\"pubsub\",\"pubsub\":" + JSONValue.toJSONString(ad) + "}}";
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

        JSONObject latestSubscribe(String topic) {
            return child(latestSubscribeMessage(topic), "subscribe");
        }

        void accept(String topic) {
            receive("{\"type\":\"subscribeResponse\",\"parentId\":\"" + latestSubscribeMessage(topic).get("id")
                    + "\",\"subscribeResponse\":{\"result\":\"ok\"}}");
        }

        private JSONObject latestSubscribeMessage(String topic) {
            JSONObject result = null;
            for (JSONObject message : sent) {
                if ("subscribe".equals(message.get("type"))
                        && topic.equals(child(child(message, "subscribe"), "pubsub").get("topic"))) {
                    result = message;
                }
            }
            assertNotNull("Not subscribed: " + topic, result);
            return result;
        }

        List<Object> unsubscribedIds() {
            List<Object> result = new ArrayList<>();
            for (JSONObject message : sent) {
                if ("unsubscribe".equals(message.get("type"))) {
                    result.add(child(message, "unsubscribe").get("id"));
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
