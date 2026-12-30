
package chatty.gui;

import chatty.TwitchClient;
import chatty.User;
import chatty.gui.components.Channel;
import chatty.util.MiscUtil;
import chatty.util.api.StreamInfo;
import chatty.util.api.pointsfeed.AdStart;
import chatty.util.irc.MsgTags;
import chatty.util.modview.AdAlert;
import chatty.util.modview.AdSchedule;
import chatty.util.modview.AdSnooze;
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
 * Shows when the next ad starts in the open channels and offers to snooze it,
 * based on what the browser extension reads from mod view. Must only be used in
 * the EDT.
 */
public class NextAdManager {

    private static final Logger LOGGER = Logger.getLogger(NextAdManager.class.getName());

    // The browser extension connects to this port, so it can't be changed only here
    public static final int PORT = 41325;

    private static final int UPDATE_DELAY = 1000;

    /**
     * Where the lines about snoozing an ad are shown.
     */
    public interface Lines {

        void print(Channel channel, String text, MsgTags tags);

        /**
         * Removes the link everywhere, the rest of the line stays.
         */
        void removeSnoozeLink(String offerId);

    }

    private final TwitchClient client;
    private final Channels channels;
    private final Lines lines;
    private final NextAds nextAds;
    private final Timer timer = new Timer(UPDATE_DELAY, e -> tick());
    private final Map<String, String> lastLogged = new HashMap<>();
    // The channel for each offer to snooze an ad that can be clicked
    private final Map<String, String> snoozeOffers = new HashMap<>();

    private boolean isEnabled;
    private ModViewServer server;
    private ModViewServer.Status status = ModViewServer.Status.OFF;
    private Consumer<ModViewServer.Status> statusListener = s -> {};

    public NextAdManager(TwitchClient client, Channels channels, Lines lines) {
        this.client = client;
        this.channels = channels;
        this.lines = lines;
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
            showSnooze(nextAds.connectionLost());
            // Nothing would check later whether the last click had a result
            showSnooze(nextAds.tickSnooze(Long.MAX_VALUE));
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
        showSnooze(stream, nextAds.adStarted(stream, ad, System.currentTimeMillis()));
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

    /**
     * The user clicked on the link to snooze an ad. Does nothing if the ad
     * can't be snoozed anymore.
     *
     * @param offerId The target of the link
     */
    public void snooze(String offerId) {
        lines.removeSnoozeLink(offerId);
        String stream = snoozeOffers.remove(offerId);
        AdSnooze.Request request = stream != null
                ? nextAds.clickSnooze(stream, offerId, System.currentTimeMillis())
                : null;
        if (request == null) {
            LOGGER.info("[NextAd] Clicked on outdated snooze offer " + offerId);
            return;
        }
        LOGGER.info(String.format("[NextAd] %s Clicked on snooze offer %s, request %d for alert %s",
                stream, offerId, request.number(), request.alertId()));
        if (server == null || !server.snooze(stream, request.alertId(), request.number())) {
            LOGGER.warning("[NextAd] Snooze request couldn't be sent");
            showSnooze(stream, nextAds.snoozeNotSent(stream));
        }
    }

    private void showSnooze(Map<String, List<AdSnooze.Event>> events) {
        events.forEach(this::showSnooze);
    }

    private void showSnooze(String stream, List<AdSnooze.Event> events) {
        for (AdSnooze.Event event : events) {
            LOGGER.info(String.format("[NextAd] %s %s", stream, event));
            switch (event) {
                case AdSnooze.Offer offer -> {
                    snoozeOffers.put(offer.offerId(), stream);
                    printSnooze(stream, offer.text(), MsgTags.createLinks(
                            new MsgTags.Link(MsgTags.Link.Type.SNOOZE_AD, offer.offerId(), offer.label())));
                }
                case AdSnooze.Withdraw withdraw -> {
                    snoozeOffers.remove(withdraw.offerId());
                    lines.removeSnoozeLink(withdraw.offerId());
                }
                case AdSnooze.Info info -> printSnooze(stream, info.text(), MsgTags.EMPTY);
            }
        }
    }

    private void printSnooze(String stream, String text, MsgTags tags) {
        Channel channel = getModeratedChannel(stream);
        if (channel != null) {
            lines.print(channel, text, tags);
        }
    }

    /**
     * @return The channel if it is open and the user is a moderator there,
     * otherwise null
     */
    private Channel getModeratedChannel(String stream) {
        for (Channel channel : channels.getChannelsOfType(Channel.Type.CHANNEL)) {
            if (stream.equals(channel.getStreamName())) {
                return isModerator(channel) ? channel : null;
            }
        }
        return null;
    }

    private boolean isModerator(Channel channel) {
        User localUser = client.getLocalUser(channel.getChannel());
        return localUser != null && localUser.hasModeratorRights();
    }

    private void tick() {
        showSnooze(nextAds.tickSnooze(System.currentTimeMillis()));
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
        boolean isModerator = isModerator(channel);
        // The cached one, because this must not cause requests every second
        StreamInfo info = client.api.getCachedStreamInfo(stream);
        boolean isLive = info != null && info.isValidEnough() && info.getOnline();

        NextAd.Display display = nextAds.display(stream, now, isLive, isModerator);
        channel.setNextAd(status == ModViewServer.Status.CONNECTED ? display : display.withoutExtension());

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
            showSnooze(nextAds.connectionLost());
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
        if (message.channel() == null) {
            return;
        }
        // Snoozing is only offered where the line about it is shown
        ModViewMessage allowed = getModeratedChannel(message.channel()) != null ? message : message.withoutAlert();
        showSnooze(message.channel(), nextAds.message(allowed, System.currentTimeMillis()));
    }

    /**
     * The schedule sometimes disappears from mod view shortly before an ad, this
     * is to find out why.
     */
    private void logChange(ModViewMessage message) {
        if (message.channel() == null) {
            return;
        }
        if (message.type() == ModViewMessage.Type.SNOOZE) {
            LOGGER.info(String.format("[NextAd] %s Snooze request %d: %s",
                    message.channel(), message.request(), message.result()));
            return;
        }
        String text = String.format("%s access: %s loaded: %s update: %s alert: %s",
                message.type(), message.access(),
                describe(message.loaded()), describe(message.update()), describe(message.alert()));
        if (!Objects.equals(lastLogged.put(message.channel(), text), text)) {
            LOGGER.info(String.format("[NextAd] %s %s", message.channel(), text));
        }
    }

    private static String describe(AdSchedule schedule) {
        return schedule == null ? "none" : schedule.kind() + " " + schedule.ads();
    }

    private static String describe(AdAlert alert) {
        return alert == null ? "none" : String.format("%s %s/%s%s",
                alert.id(), alert.left(), alert.max(), alert.isEnabled() ? "" : " (button not available)");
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
