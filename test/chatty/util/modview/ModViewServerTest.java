
package chatty.util.modview;

import chatty.util.modview.ModViewServer.Status;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.json.simple.parser.JSONParser;
import org.junit.After;
import static org.junit.Assert.*;
import org.junit.Test;

public class ModViewServerTest {

    private static final String CODE = "test-code";
    private static final String EXTENSION = "chrome-extension://example";
    private static final String HELLO = "{\"type\":\"hello\",\"version\":1,\"code\":\"" + CODE + "\"}";
    private static final String PING = "{\"type\":\"ping\"}";

    private final BlockingQueue<Status> statuses = new LinkedBlockingQueue<>();
    private final BlockingQueue<ModViewMessage> messages = new LinkedBlockingQueue<>();
    private ModViewServer server;

    @After
    public void stopServer() {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    public void test_handshake_webPageOrigin_isRefused() throws Exception {
        start(5000);
        assertFalse(new Client("https://www.twitch.tv").connectBlocking(5, TimeUnit.SECONDS));
        assertFalse(new Client(null).connectBlocking(5, TimeUnit.SECONDS));
        assertFalse(new Client("https://chrome-extension://example").connectBlocking(5, TimeUnit.SECONDS));
    }

    @Test
    public void test_hello_wrongCode_closes4001() throws Exception {
        start(5000);
        Client client = connect();
        client.send(HELLO.replace(CODE, "wrong"));
        assertEquals(4001, client.nextClose());
        assertNull(statuses.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    public void test_hello_missing_closesAfterTimeout() throws Exception {
        start(200);
        assertEquals(4001, connect().nextClose());
    }

    @Test
    public void test_message_beforeHello_isNotDelivered() throws Exception {
        start(5000);
        Client client = connect();
        client.send(PING);
        assertEquals(4001, client.nextClose());
        assertNull(messages.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    public void test_hello_rightCode_connectsAndDeliversTab() throws Exception {
        start(300);
        Client client = pair();
        client.send("not json");
        client.send("{\"type\":\"tab\",\"channel\":\"example\",\"page\":1}");
        assertEquals("example", messages.poll(5, TimeUnit.SECONDS).channel());
        // Must outlast the time limit for pairing
        assertNull(client.closes.poll(600, TimeUnit.MILLISECONDS));
    }

    @Test
    public void test_open_sendsOnlyWhenPairedAndValid() throws Exception {
        start(5000);
        assertFalse(server.open("example"));
        Client client = pair();
        assertFalse(server.open("a/b"));
        assertTrue(server.open("example"));
        assertEquals(Map.of("type", "open", "channel", "example"), new JSONParser().parse(client.next()));
    }

    @Test
    public void test_snooze_sendsOnlyWhenPairedAndValid() throws Exception {
        start(5000);
        assertFalse(server.snooze("example", "a", 7));
        Client client = pair();
        assertFalse(server.snooze("a/b", "a", 7));
        assertTrue(server.snooze("example", "a\"1", 7));
        assertEquals(Map.of("type", "snooze", "channel", "example", "alert", "a\"1", "request", 7L),
                new JSONParser().parse(client.next()));
    }

    @Test
    public void test_secondPairing_replacesFirst() throws Exception {
        start(5000);
        Client first = pair();
        Client second = connect();
        second.send(HELLO);
        assertEquals("{\"type\":\"welcome\"}", second.next());
        assertEquals(4002, first.nextClose());
        assertNull(statuses.poll(300, TimeUnit.MILLISECONDS));
        assertTrue(server.open("example"));
        assertNotNull(second.next());
    }

    @Test
    public void test_disconnect_reportsWaiting() throws Exception {
        start(5000);
        pair().close();
        assertEquals(Status.WAITING, nextStatus());
        assertFalse(server.open("example"));
    }

    @Test
    public void test_start_portInUse_reportsIt() throws Exception {
        try (ServerSocket other = new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))) {
            server = new ModViewServer(other.getLocalPort(), CODE, listener());
            server.start();
            assertEquals(Status.PORT_IN_USE, nextStatus());
        }
    }

    @Test
    public void test_stopAndStart_samePort_works() throws Exception {
        start(5000);
        Client client = pair();
        int port = server.getPort();
        server.stop();
        assertEquals(Status.OFF, nextStatus());
        client.nextClose();
        server = new ModViewServer(port, CODE, listener());
        server.start();
        assertEquals(Status.WAITING, nextStatus());
        server.stop();
        server.start();
        assertEquals(Status.OFF, nextStatus());
        assertEquals(Status.WAITING, nextStatus());
        pair();
    }

    @Test
    public void test_listensOnLoopbackOnly() throws Exception {
        start(5000);
        assertTrue(server.getAddress().getAddress().isLoopbackAddress());
    }

    @Test
    public void test_createCode_isLongAndRandom() {
        assertTrue(ModViewServer.createCode().matches("[0-9a-f]{32}"));
        assertNotEquals(ModViewServer.createCode(), ModViewServer.createCode());
    }

    private void start(long pairingTimeout) throws Exception {
        server = new ModViewServer(0, CODE, listener(), pairingTimeout);
        server.start();
        assertEquals(Status.WAITING, nextStatus());
    }

    private Client connect() throws Exception {
        Client client = new Client(EXTENSION);
        assertTrue(client.connectBlocking(5, TimeUnit.SECONDS));
        return client;
    }

    private Client pair() throws Exception {
        Client client = connect();
        client.send(HELLO);
        assertEquals("{\"type\":\"welcome\"}", client.next());
        assertEquals(Status.CONNECTED, nextStatus());
        return client;
    }

    private Status nextStatus() throws Exception {
        return statuses.poll(5, TimeUnit.SECONDS);
    }

    private ModViewServer.Listener listener() {
        return new ModViewServer.Listener() {
            @Override
            public void onStatus(Status status) {
                statuses.add(status);
            }

            @Override
            public void onMessage(ModViewMessage message) {
                messages.add(message);
            }
        };
    }

    private class Client extends WebSocketClient {

        final BlockingQueue<String> received = new LinkedBlockingQueue<>();
        final BlockingQueue<Integer> closes = new LinkedBlockingQueue<>();

        Client(String origin) {
            super(URI.create("ws://127.0.0.1:" + server.getPort()),
                    origin == null ? Map.of() : Map.of("Origin", origin));
        }

        String next() throws Exception {
            return received.poll(5, TimeUnit.SECONDS);
        }

        int nextClose() throws Exception {
            Integer code = closes.poll(5, TimeUnit.SECONDS);
            assertNotNull("not closed", code);
            return code;
        }

        @Override
        public void onOpen(ServerHandshake handshake) {
        }

        @Override
        public void onMessage(String message) {
            received.add(message);
        }

        @Override
        public void onClose(int code, String reason, boolean remote) {
            closes.add(code);
        }

        @Override
        public void onError(Exception ex) {
        }

    }

}
