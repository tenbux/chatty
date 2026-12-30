
package chatty.gui;

import chatty.TwitchClient;
import chatty.User;
import chatty.gui.components.Channel;
import chatty.util.MiscUtil;
import chatty.util.api.StreamInfo;
import chatty.util.api.pointsfeed.AdStart;
import chatty.util.modview.AdSchedule;
import chatty.util.modview.ModViewMessage;
import chatty.util.modview.ModViewServer;
import chatty.util.modview.NextAd;
import chatty.util.modview.NextAds;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.logging.Logger;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Shows when the next ad starts in the open channels, based on what the browser
 * extension reads from mod view. Must only be used in the EDT.
 */
public class NextAdManager {

    private static final Logger LOGGER = Logger.getLogger(NextAdManager.class.getName());

    // The browser extension connects to this port, so it can't be changed only here
    public static final int PORT = 41325;

    private static final int UPDATE_DELAY = 1000;

    private final TwitchClient client;
    private final Channels channels;
    private final NextAds nextAds;
    private final Timer timer = new Timer(UPDATE_DELAY, e -> update());
    private final Map<String, String> lastLogged = new HashMap<>();

    private boolean isEnabled;
    private ModViewServer server;
    private ModViewServer.Status status = ModViewServer.Status.OFF;
    private Consumer<ModViewServer.Status> statusListener = s -> {};

    public NextAdManager(TwitchClient client, Channels channels) {
        this.client = client;
        this.channels = channels;
        this.nextAds = new NextAds(getNoAccessSetting(), list -> {
            client.settings.putList("nextAdNoAccess", list);
            client.settings.setSettingChanged("nextAdNoAccess");
        });
    }

    @SuppressWarnings("unchecked")
    private List<String> getNoAccessSetting() {
        return client.settings.getList("nextAdNoAccess");
    }

    /**
     * Applies the current setting, does nothing if it is applied already.
     */
    public void updateEnabled() {
        boolean enable = client.settings.getBoolean("nextAd");
        if (enable == isEnabled) {
            return;
        }
        isEnabled = enable;
        if (enable) {
            if (server == null) {
                server = new ModViewServer(PORT, getPairingCode(), new ServerListener());
            }
            server.start();
            timer.start();
            update();
        }
        else {
            stop();
            for (Channel channel : channels.getChannelsOfType(Channel.Type.CHANNEL)) {
                channel.setNextAd(NextAd.NOTHING);
            }
        }
    }

    /**
     * Closes the connection to the extension and stops all updates.
     */
    public void stop() {
        timer.stop();
        if (server != null) {
            server.stop();
        }
    }

    /**
     * Copies the code that the extension needs to connect to the clipboard.
     */
    public void copyPairingCode() {
        MiscUtil.copyToClipboard(getPairingCode());
    }

    private String getPairingCode() {
        String code = client.settings.getString("nextAdPairingCode");
        if (code.isEmpty()) {
            code = ModViewServer.createCode();
            client.settings.setString("nextAdPairingCode", code);
        }
        return code;
    }

    /**
     * @param listener Receives the current status now and each time it changes
     */
    public void setStatusListener(Consumer<ModViewServer.Status> listener) {
        statusListener = listener;
        listener.accept(status);
    }

    public void adStarted(String stream, AdStart ad) {
        nextAds.adStarted(stream, ad, System.currentTimeMillis());
        if (isEnabled) {
            update();
        }
    }

    /**
     * Opens mod view in the background if the extension is connected, otherwise
     * in the default browser.
     *
     * @param stream The channel name
     */
    public void openModView(String stream) {
        if (server == null || !server.open(stream)) {
            UrlOpener.openUrl("https://www.twitch.tv/moderator/" + stream);
        }
    }

    /**
     * @param stream The channel name
     * @return true if mod view didn't let the user see the ad schedule before,
     * so the channel is left out until checked again
     */
    public boolean canCheckAgain(String stream) {
        return isEnabled && stream != null && !nextAds.hasAccess(stream);
    }

    public void checkAgain(String stream) {
        nextAds.resetAccess(stream);
        update();
    }

    private void update() {
        long now = System.currentTimeMillis();
        for (Channel channel : channels.getChannelsOfType(Channel.Type.CHANNEL)) {
            String stream = channel.getStreamName();
            if (stream != null) {
                update(channel, stream, now);
            }
        }
    }

    private void update(Channel channel, String stream, long now) {
        User localUser = client.getLocalUser(channel.getChannel());
        boolean isModerator = localUser != null && localUser.hasModeratorRights();
        // The cached one, because this must not cause requests every second
        StreamInfo info = client.api.getCachedStreamInfo(stream);
        boolean isLive = info != null && info.isValidEnough() && info.getOnline();

        channel.setNextAd(nextAds.display(stream, now, isLive, isModerator));

        if (isLive
                && status == ModViewServer.Status.CONNECTED
                && client.settings.getBoolean("nextAdAutoOpen")
                && nextAds.shouldAutoOpen(stream, now, info.getTimeStartedWithPicnic(), isModerator)) {
            server.open(stream);
        }
    }

    private void statusChanged(ModViewServer.Status newStatus) {
        status = newStatus;
        LOGGER.info("[NextAd] Connection: " + newStatus);
        if (newStatus != ModViewServer.Status.CONNECTED) {
            nextAds.connectionLost();
            lastLogged.clear();
        }
        statusListener.accept(newStatus);
    }

    private void messageReceived(ModViewMessage message) {
        // Can still be waiting in the queue after turning it off
        if (!isEnabled) {
            return;
        }
        logChange(message);
        nextAds.message(message, System.currentTimeMillis());
    }

    /**
     * The schedule sometimes disappears from mod view shortly before an ad, this
     * is to find out why.
     */
    private void logChange(ModViewMessage message) {
        if (message.channel() == null) {
            return;
        }
        String text = String.format("%s access: %s loaded: %s update: %s",
                message.type(), message.access(),
                describe(message.loaded()), describe(message.update()));
        if (!Objects.equals(lastLogged.put(message.channel(), text), text)) {
            LOGGER.info(String.format("[NextAd] %s %s", message.channel(), text));
        }
    }

    private static String describe(AdSchedule schedule) {
        return schedule == null ? "none" : schedule.kind() + " " + schedule.ads();
    }

    private class ServerListener implements ModViewServer.Listener {

        @Override
        public void onStatus(ModViewServer.Status newStatus) {
            SwingUtilities.invokeLater(() -> statusChanged(newStatus));
        }

        @Override
        public void onMessage(ModViewMessage message) {
            SwingUtilities.invokeLater(() -> messageReceived(message));
        }

    }

}
