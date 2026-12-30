
package chatty.util.modview;

import chatty.util.api.pointsfeed.AdStart;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Keeps track of the next ad in all channels. Not thread-safe, must only be
 * used in the EDT. All times are in milliseconds.
 */
public class NextAds {

    // Further off means that the clocks differ
    private static final long MAX_SERVER_TIME_DIFFERENCE = 30 * 1000;

    private final Map<String, NextAd> channels = new HashMap<>();
    private final Map<String, Long> openedForStream = new HashMap<>();
    private final Set<String> noAccess;
    private final Consumer<List<String>> noAccessListener;

    /**
     * @param noAccess Channels where the user may not see the ad schedule
     * @param noAccessListener Receives the new list when it changes
     */
    public NextAds(Collection<String> noAccess, Consumer<List<String>> noAccessListener) {
        this.noAccess = new LinkedHashSet<>(noAccess);
        this.noAccessListener = noAccessListener;
    }

    /**
     * @param message A message about a mod view tab, others are ignored
     * @param now The current time
     */
    public void message(ModViewMessage message, long now) {
        if (message.channel() == null) {
            return;
        }
        NextAd ad = get(message.channel());
        ad.update(message, now);
        if (Boolean.TRUE.equals(message.access())) {
            resetAccess(message.channel());
        }
        else if (ad.isAccessDenied() && noAccess.add(message.channel())) {
            noAccessListener.accept(new ArrayList<>(noAccess));
        }
    }

    /**
     * The browser extension is not connected anymore.
     */
    public void connectionLost() {
        channels.values().forEach(NextAd::disconnected);
    }

    public void adStarted(String channel, AdStart ad, long now) {
        get(channel).adStarted(ad.seconds(), getStartTime(ad, now));
    }

    private static long getStartTime(AdStart ad, long now) {
        if (ad.serverTime() == null) {
            return now;
        }
        try {
            long serverTime = (long) (Double.parseDouble(ad.serverTime()) * 1000);
            return Math.abs(now - serverTime) <= MAX_SERVER_TIME_DIFFERENCE ? serverTime : now;
        }
        catch (NumberFormatException ex) {
            return now;
        }
    }

    /**
     * @param channel The channel name
     * @return false if mod view didn't let the user see the ad schedule
     */
    public boolean hasAccess(String channel) {
        return !noAccess.contains(channel);
    }

    /**
     * Forgets that the user may not see the ad schedule.
     *
     * @param channel The channel name
     */
    public void resetAccess(String channel) {
        if (noAccess.remove(channel)) {
            noAccessListener.accept(new ArrayList<>(noAccess));
        }
    }

    public NextAd.Display display(String channel, long now, boolean isLive, boolean isModerator) {
        return get(channel).display(now, isLive, isModerator, hasAccess(channel));
    }

    /**
     * Whether to open mod view for a live stream. Is only true once for each
     * stream, so it should only be called when opening is possible.
     *
     * @param channel The channel name
     * @param now The current time
     * @param streamStartedAt When the stream started, or -1 if unknown
     * @param isModerator Whether the user is a moderator in the channel
     * @return true if it should be opened now
     */
    public boolean shouldAutoOpen(String channel, long now, long streamStartedAt, boolean isModerator) {
        if (!isModerator || streamStartedAt == -1 || !hasAccess(channel)) {
            return false;
        }
        Long previous = openedForStream.put(channel, streamStartedAt);
        return (previous == null || previous != streamStartedAt) && !get(channel).isConnected(now);
    }

    private NextAd get(String channel) {
        return channels.computeIfAbsent(channel,
                c -> new NextAd(Locale.getDefault(Locale.Category.FORMAT), ZoneId.systemDefault()));
    }

}
