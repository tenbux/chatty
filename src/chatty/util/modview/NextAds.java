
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
import java.util.function.Function;

/**
 * Keeps track of the next ad in all channels. Not thread-safe, must only be
 * used in the EDT. All times are in milliseconds.
 */
public class NextAds {

    // Further off means that the clocks differ
    private static final long MAX_SERVER_TIME_DIFFERENCE = 30 * 1000;

    private final Map<String, NextAd> channels = new HashMap<>();
    private final Map<String, AdSnooze> snoozes = new HashMap<>();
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
     * @return What to show in the channel's chat
     */
    public List<AdSnooze.Event> message(ModViewMessage message, long now) {
        if (message.channel() == null) {
            return List.of();
        }
        if (message.type() == ModViewMessage.Type.SNOOZE) {
            return getSnooze(message.channel()).message(message, null, now);
        }
        NextAd ad = get(message.channel());
        ad.update(message, now);
        if (Boolean.TRUE.equals(message.access())) {
            resetAccess(message.channel());
        }
        else if (ad.isAccessDenied() && noAccess.add(message.channel())) {
            noAccessListener.accept(new ArrayList<>(noAccess));
        }
        return getSnooze(message.channel()).message(message, ad.getNext(now), now);
    }

    /**
     * The browser extension is not connected anymore.
     *
     * @return What to show, by channel
     */
    public Map<String, List<AdSnooze.Event>> connectionLost() {
        channels.values().forEach(NextAd::disconnected);
        return collect(AdSnooze::disconnected);
    }

    /**
     * @param channel The channel name
     * @param ad The ad that started
     * @param now The current time
     * @return What to show in the channel's chat
     */
    public List<AdSnooze.Event> adStarted(String channel, AdStart ad, long now) {
        get(channel).adStarted(ad.seconds(), getStartTime(ad, now));
        return getSnooze(channel).adStarted();
    }

    /**
     * The user clicked on an offer to snooze an ad.
     *
     * @param channel The channel name
     * @param offerId The offer
     * @param now The current time
     * @return What to send to the extension, or null if the click doesn't count
     */
    public AdSnooze.Request clickSnooze(String channel, String offerId, long now) {
        return getSnooze(channel).click(offerId, now);
    }

    /**
     * The request from the last click couldn't be sent.
     *
     * @param channel The channel name
     * @return What to show in the channel's chat
     */
    public List<AdSnooze.Event> snoozeNotSent(String channel) {
        return getSnooze(channel).notSent();
    }

    /**
     * Has to be called regularly to notice when a snooze has no result.
     *
     * @param now The current time
     * @return What to show, by channel
     */
    public Map<String, List<AdSnooze.Event>> tickSnooze(long now) {
        return collect(snooze -> snooze.tick(now));
    }

    private Map<String, List<AdSnooze.Event>> collect(Function<AdSnooze, List<AdSnooze.Event>> action) {
        Map<String, List<AdSnooze.Event>> result = new HashMap<>();
        snoozes.forEach((channel, snooze) -> {
            List<AdSnooze.Event> events = action.apply(snooze);
            if (!events.isEmpty()) {
                result.put(channel, events);
            }
        });
        return result;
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

    private AdSnooze getSnooze(String channel) {
        return snoozes.computeIfAbsent(channel, c -> new AdSnooze(get(c)::time));
    }

    private NextAd get(String channel) {
        return channels.computeIfAbsent(channel,
                c -> new NextAd(Locale.getDefault(Locale.Category.FORMAT), ZoneId.systemDefault()));
    }

}
