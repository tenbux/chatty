package chatty;

import chatty.util.settings.Settings;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * JOINs are sent one at a time with a delay, so the connection can be lost
 * while channels are still waiting. Runs against a local IRC server.
 */
public class TwitchConnectionRejoinTest {

    private static final String[] CHANNELS = {"#channel_a", "#channel_b", "#channel_c"};
    private static final int TIMEOUT_SECONDS = 10;
    
    /**
     * Longer than the delay between two JOINs.
     */
    private static final int NO_MORE_JOINS_MS = 1500;

    private FakeIrcServer server;
    private TwitchConnection connection;
    private final BlockingQueue<String> disconnects = new LinkedBlockingQueue<>();

    @Before
    public void setUp() throws IOException {
        server = new FakeIrcServer();
        Settings settings = new Settings(null, null);
        settings.addString("spamProtection", "18/30");
        settings.addBoolean("capitalizedNames", false);
        settings.addBoolean("membershipEnabled", false);
        settings.addLong("clearUserMessages", -1);
        settings.addList("securedPorts", new ArrayList<>(), chatty.util.settings.Setting.LONG);
        TwitchConnection.ConnectionListener listener = (TwitchConnection.ConnectionListener) Proxy.newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{TwitchConnection.ConnectionListener.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("onDisconnect")) {
                        disconnects.add("disconnected");
                    }
                    return null;
                });
        connection = new TwitchConnection(listener, settings, "test", new RoomManager(room -> {}));
    }

    @After
    public void tearDown() throws IOException {
        connection.disconnect();
        server.close();
    }

    @Test
    public void should_joinQueuedChannels_when_connectionIsLostWhileJoining() throws Exception {
        connectAndAwaitFirstJoin(CHANNELS);
        server.dropConnection();
        assertEquals(Set.of(CHANNELS), awaitJoins(2, CHANNELS.length));
    }

    @Test
    public void should_joinQueuedChannels_when_userReconnectsWhileJoining() throws Exception {
        connectAndAwaitFirstJoin(CHANNELS);
        disconnectAndWait();
        connect(connection.getChannelsToRejoin().toArray(new String[0]));
        assertEquals(Set.of(CHANNELS), awaitJoins(2, CHANNELS.length));
    }

    @Test
    public void should_keepChannels_when_connectionEndsBeforeAnyJoin() throws Exception {
        connectWithoutLogin(CHANNELS);
        disconnectAndWait();
        assertEquals(Set.of(CHANNELS), connection.getChannelsToRejoin());
    }

    @Test
    public void should_notRejoinChannel_when_closedWhileQueued() throws Exception {
        connectAndAwaitFirstJoin(CHANNELS);
        connection.closeChannel("#channel_c");
        server.dropConnection();
        assertEquals(Set.of("#channel_a", "#channel_b"), awaitJoins(2, 2));
        assertNull(server.joins.poll(NO_MORE_JOINS_MS, TimeUnit.MILLISECONDS));
    }

    @Test
    public void should_notJoinChannel_when_closedBeforeLoginSucceeds() throws Exception {
        connectWithoutLogin(CHANNELS);
        connection.closeChannel("#channel_c");
        server.acceptsLogin = true;
        server.dropConnection();
        assertEquals(Set.of("#channel_a", "#channel_b"), awaitJoins(2, 2));
        assertNull(server.joins.poll(NO_MORE_JOINS_MS, TimeUnit.MILLISECONDS));
    }

    @Test
    public void should_forgetQueuedChannels_when_connectingToOtherChannels() throws Exception {
        connectWithoutLogin(CHANNELS);
        disconnectAndWait();
        server.acceptsLogin = true;
        connect("#other");
        assertEquals(Set.of("#other"), awaitJoins(2, 1));
        assertEquals(Set.of("#other"), connection.getChannelsToRejoin());
    }

    private void connect(String... channels) {
        connection.connect("127.0.0.1", String.valueOf(server.getPort()), "tester", "", channels);
    }

    private void connectAndAwaitFirstJoin(String... channels) throws InterruptedException {
        connect(channels);
        assertEquals(new Join(1, channels[0]), server.joins.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }

    private void connectWithoutLogin(String... channels) throws InterruptedException {
        server.acceptsLogin = false;
        connect(channels);
        assertNotNull(server.logins.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }

    private void disconnectAndWait() throws InterruptedException {
        connection.disconnect();
        assertNotNull(disconnects.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }

    /**
     * Skips JOINs from earlier connections, since a slow test run can let more
     * than one through before the connection is dropped.
     */
    private Set<String> awaitJoins(int connectionNumber, int count) throws InterruptedException {
        Set<String> result = new HashSet<>();
        Join join;
        while (result.size() < count
                && (join = server.joins.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS)) != null) {
            if (join.connectionNumber == connectionNumber) {
                result.add(join.channel);
            }
        }
        return result;
    }

    private record Join(int connectionNumber, String channel) {
    }

    /**
     * Accepts one connection at a time, confirms the login and all JOINs.
     */
    private static class FakeIrcServer {

        private final ServerSocket serverSocket = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"));
        private final BlockingQueue<Join> joins = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> logins = new LinkedBlockingQueue<>();
        private volatile boolean acceptsLogin = true;
        private volatile Socket client;

        FakeIrcServer() throws IOException {
            Thread thread = new Thread(this::run, "FakeIrcServer");
            thread.setDaemon(true);
            thread.start();
        }

        int getPort() {
            return serverSocket.getLocalPort();
        }

        void dropConnection() throws IOException {
            client.close();
        }

        void close() throws IOException {
            serverSocket.close();
            if (client != null) {
                client.close();
            }
        }

        private void run() {
            int connectionNumber = 0;
            while (!serverSocket.isClosed()) {
                try (Socket socket = serverSocket.accept()) {
                    client = socket;
                    handle(socket, ++connectionNumber);
                } catch (IOException ex) {
                    // Expected when a test drops the connection or closes the server
                    System.out.println("Fake IRC connection ended: "+ex);
                }
            }
        }

        private void handle(Socket socket, int connectionNumber) throws IOException {
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            OutputStream out = socket.getOutputStream();
            String line;
            while ((line = in.readLine()) != null) {
                if (line.startsWith("USER ")) {
                    logins.add(line);
                    if (acceptsLogin) {
                        send(out, ":localhost 004 tester :-");
                    }
                } else if (line.startsWith("JOIN ")) {
                    String channel = line.substring("JOIN ".length());
                    send(out, ":tester!tester@localhost JOIN "+channel);
                    joins.add(new Join(connectionNumber, channel));
                }
            }
        }

        private static void send(OutputStream out, String line) throws IOException {
            out.write((line+"\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

    }

}
