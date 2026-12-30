
package chatty.util.modview;

import chatty.util.JSONUtil;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.java_websocket.WebSocket;
import org.java_websocket.drafts.Draft;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.exceptions.InvalidDataException;
import org.java_websocket.framing.CloseFrame;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.handshake.ServerHandshakeBuilder;
import org.java_websocket.server.WebSocketServer;

/**
 * Accepts a connection from the browser extension on this computer. One
 * extension at a time can be paired, by sending the pairing code first.
 */
public class ModViewServer {

    private static final Logger LOGGER = Logger.getLogger(ModViewServer.class.getName());

    private static final String EXTENSION_ORIGIN = "chrome-extension://";
    private static final int MAX_MESSAGE_SIZE = 64 * 1024;
    private static final long PAIRING_TIMEOUT = 5000;
    private static final int STOP_TIMEOUT = 1000;

    private static final int CLOSE_NOT_PAIRED = 4001;
    private static final int CLOSE_REPLACED = 4002;

    public enum Status { OFF, PORT_IN_USE, WAITING, CONNECTED }

    /**
     * Called from different threads.
     */
    public interface Listener {

        void onStatus(Status status);

        /**
         * @param message A message from the paired extension
         */
        void onMessage(ModViewMessage message);

    }

    private final int port;
    private final byte[] code;
    private final Listener listener;
    private final long pairingTimeout;

    // Starting and stopping wait for each other here, so that the port is free
    // again before it is used the next time
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "ModViewServer");
        thread.setDaemon(true);
        return thread;
    });

    private volatile Server server;

    /**
     * @param port The port to listen on, or 0 for any free one
     * @param code The code the extension has to send
     * @param listener Receives changes and messages
     */
    public ModViewServer(int port, String code, Listener listener) {
        this(port, code, listener, PAIRING_TIMEOUT);
    }

    ModViewServer(int port, String code, Listener listener, long pairingTimeout) {
        this.port = port;
        this.code = code.getBytes(StandardCharsets.UTF_8);
        this.listener = listener;
        this.pairingTimeout = pairingTimeout;
    }

    /**
     * Starts listening. Returns at once, the result is reported to the
     * listener. Does nothing if already started.
     */
    public void start() {
        executor.execute(() -> {
            if (server == null) {
                server = new Server();
                server.start();
            }
        });
    }

    /**
     * Closes the connection and stops listening. Returns at once.
     */
    public void stop() {
        executor.execute(() -> {
            Server stopping = server;
            if (stopping == null) {
                return;
            }
            server = null;
            try {
                stopping.stop(STOP_TIMEOUT);
            }
            catch (InterruptedException ex) {
                LOGGER.log(Level.WARNING, "Interrupted while closing the mod view connection", ex);
                Thread.currentThread().interrupt();
            }
            listener.onStatus(Status.OFF);
        });
    }

    /**
     * @return The port it listens on, only valid while it is listening
     */
    public int getPort() {
        Server current = server;
        return current == null ? port : current.getPort();
    }

    InetSocketAddress getAddress() {
        return server.getAddress();
    }

    /**
     * Asks the extension to open mod view in a background tab.
     *
     * @param channel The channel name
     * @return false if that isn't possible right now
     */
    public boolean open(String channel) {
        Server current = server;
        return current != null
                && ModViewMessage.isValidChannel(channel)
                && current.sendToPaired(JSONUtil.listMapToJSON("type", "open", "channel", channel));
    }

    /**
     * Asks the extension to press Twitch's Snooze button once.
     *
     * @param channel The channel name
     * @param alertId The alert the button has to belong to
     * @param request A number that the answer will contain
     * @return false if that isn't possible right now
     */
    public boolean snooze(String channel, String alertId, int request) {
        Server current = server;
        return current != null
                && ModViewMessage.isValidChannel(channel)
                && current.sendToPaired(JSONUtil.listMapToJSON(
                        "type", "snooze", "channel", channel, "alert", alertId, "request", request));
    }

    /**
     * @return A new random pairing code
     */
    public static String createCode() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private class Server extends WebSocketServer {

        private WebSocket paired;

        Server() {
            super(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1,
                    List.<Draft>of(new Draft_6455(Collections.emptyList(), MAX_MESSAGE_SIZE)));
            // Otherwise the port can stay blocked for a while after a restart
            setReuseAddr(true);
        }

        private boolean isCurrent() {
            return server == this;
        }

        @Override
        public ServerHandshakeBuilder onWebsocketHandshakeReceivedAsServer(WebSocket conn, Draft draft,
                ClientHandshake request) throws InvalidDataException {
            // Any web page can connect to this computer, but can't fake its origin
            if (!request.getFieldValue("Origin").startsWith(EXTENSION_ORIGIN)) {
                throw new InvalidDataException(CloseFrame.POLICY_VALIDATION, "Origin not allowed");
            }
            return super.onWebsocketHandshakeReceivedAsServer(conn, draft, request);
        }

        @Override
        public void onStart() {
            if (isCurrent()) {
                listener.onStatus(Status.WAITING);
            }
        }

        @Override
        public void onOpen(WebSocket conn, ClientHandshake handshake) {
            executor.schedule(() -> {
                if (!isPaired(conn)) {
                    conn.close(CLOSE_NOT_PAIRED);
                }
            }, pairingTimeout, TimeUnit.MILLISECONDS);
        }

        @Override
        public void onMessage(WebSocket conn, String text) {
            ModViewMessage message = ModViewMessage.decode(text);
            if (isPaired(conn)) {
                if (message != null && message.type() != ModViewMessage.Type.HELLO && isCurrent()) {
                    listener.onMessage(message);
                }
            }
            else if (message != null && message.type() == ModViewMessage.Type.HELLO
                    && MessageDigest.isEqual(code, message.code().getBytes(StandardCharsets.UTF_8))) {
                pair(conn);
            }
            else {
                conn.close(CLOSE_NOT_PAIRED);
            }
        }

        private synchronized boolean isPaired(WebSocket conn) {
            return paired == conn;
        }

        private void pair(WebSocket conn) {
            WebSocket previous;
            synchronized (this) {
                previous = paired;
                paired = conn;
            }
            conn.send(JSONUtil.listMapToJSON("type", "welcome"));
            if (previous != null) {
                previous.close(CLOSE_REPLACED);
            }
            else if (isCurrent()) {
                listener.onStatus(Status.CONNECTED);
            }
        }

        private synchronized boolean sendToPaired(String text) {
            if (paired == null || !paired.isOpen()) {
                return false;
            }
            paired.send(text);
            return true;
        }

        @Override
        public void onClose(WebSocket conn, int closeCode, String reason, boolean remote) {
            synchronized (this) {
                if (paired != conn) {
                    return;
                }
                paired = null;
            }
            if (isCurrent()) {
                listener.onStatus(Status.WAITING);
            }
        }

        @Override
        public void onError(WebSocket conn, Exception ex) {
            if (conn != null) {
                LOGGER.info("Mod view connection error: " + ex);
            }
            else if (ex instanceof BindException) {
                LOGGER.warning("Can't listen for the mod view extension: " + ex.getMessage());
                if (isCurrent()) {
                    listener.onStatus(Status.PORT_IN_USE);
                }
            }
            else {
                LOGGER.log(Level.WARNING, "Mod view connection error", ex);
            }
        }

    }

}
