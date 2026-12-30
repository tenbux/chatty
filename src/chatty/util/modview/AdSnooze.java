
package chatty.util.modview;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Decides when snoozing the next ad is offered in one channel, and what is
 * reported about it. All times are in milliseconds. Only use in the EDT.
 */
public class AdSnooze {

    private static final long SECOND = 1000;
    private static final long RESULT_TIMEOUT = 10 * SECOND;
    // A snooze moves an ad by minutes, so anything closer is the same ad
    private static final long SAME_AD_TOLERANCE = 30 * SECOND;
    // Once more, since another alert can cover it for a moment
    private static final int MAX_OFFERS = 2;

    // Shared by all channels, since the extension ignores numbers it already had
    private static final AtomicInteger lastNumber = new AtomicInteger();

    /**
     * @param alertId The alert whose button should be pressed
     * @param number Identifies this request in the answer
     */
    public record Request(String alertId, int number) { }

    /**
     * Something to change in the channel's chat.
     */
    public sealed interface Event { }

    /**
     * @param offerId Identifies this offer when it is clicked or withdrawn
     * @param text The text to show
     * @param label The text of the link after it
     */
    public record Offer(String offerId, String text, String label) implements Event { }

    /**
     * @param offerId The offer that can't be clicked anymore
     */
    public record Withdraw(String offerId) implements Event { }

    /**
     * @param text The text to show
     */
    public record Info(String text) implements Event { }

    /**
     * What happened so far with an alert, for one ad.
     */
    private static class AlertState {

        // null if unknown
        private Instant adAt;
        private int offers;
        private boolean isDone;

    }

    private static class Pending {

        private final int number;
        private final long until;
        // When the ad was due at the time of the click, null if unknown
        private final Instant adAt;

        private Pending(int number, long until, Instant adAt) {
            this.number = number;
            this.until = until;
            this.adAt = adAt;
        }

    }

    private final Function<Instant, String> timeFormat;

    private final Map<String, AlertState> alerts = new HashMap<>();
    private String shownAlertId;
    // Belongs to an ad that is over or postponed, even if still shown
    private String outdatedAlertId;

    // null if nothing is offered
    private String offerId;
    private String offeredAlertId;
    private Pending pending;

    private boolean hasPage;
    private long page;
    private AdSchedule update;
    private Instant knownAdAt;

    /**
     * @param timeFormat Turns the time of an ad into the text to show
     */
    AdSnooze(Function<Instant, String> timeFormat) {
        this.timeFormat = timeFormat;
    }

    /**
     * @param message A TAB, CLOSED or SNOOZE message for this channel
     * @param next The ad that is counted down to, or null if none is known
     * @param now The current time
     * @return What to show
     */
    List<Event> message(ModViewMessage message, AdSchedule.Ad next, long now) {
        return switch (message.type()) {
            case TAB -> tab(message, next, now);
            case CLOSED -> disconnected();
            case SNOOZE -> pending != null && pending.number == message.request()
                    && message.result() == ModViewMessage.SnoozeResult.UNAVAILABLE ? notSent() : List.of();
            default -> List.of();
        };
    }

    private List<Event> tab(ModViewMessage message, AdSchedule.Ad next, long now) {
        List<Event> events = new ArrayList<>();
        AdAlert alert = message.alert();
        shownAlertId = alert != null ? alert.id() : null;

        String snoozed = updateSchedule(message, next, now);
        if (snoozed != null) {
            withdraw(events);
            events.add(new Info(snoozed));
            pending = null;
            alerts.clear();
            outdatedAlertId = shownAlertId;
        }
        if (!Objects.equals(shownAlertId, outdatedAlertId)) {
            outdatedAlertId = null;
        }
        if (alert == null || outdatedAlertId != null) {
            withdraw(events);
            return events;
        }
        updateOffer(events, alert, next, now);
        return events;
    }

    /**
     * @return The text to show if the ad was snoozed just now, otherwise null
     */
    private String updateSchedule(ModViewMessage message, AdSchedule.Ad next, long now) {
        if (!hasPage || message.page() != page) {
            // What the page already had may have happened long ago
            hasPage = true;
            page = message.page();
            update = message.update();
            knownAdAt = next != null ? next.at() : null;
            return null;
        }
        String result = null;
        if (message.update() != null && !message.update().equals(update)) {
            update = message.update();
            result = getSnoozedText(update, now);
        }
        if (next != null) {
            knownAdAt = next.at();
        }
        return result;
    }

    private String getSnoozedText(AdSchedule schedule, long now) {
        boolean isAutomatic = "AutoSnooze".equals(schedule.kind());
        if (!isAutomatic && !"Snooze".equals(schedule.kind()) || schedule.ads() == null) {
            return null;
        }
        // The other copy of the schedule can have the new time already
        Instant before = pending != null ? pending.adAt : knownAdAt;
        if (before == null && pending == null) {
            // Can be from an earlier snooze if the schedule was missing until now
            return null;
        }
        Instant after = schedule.ads().stream()
                .map(AdSchedule.Ad::at)
                .filter(at -> at.toEpochMilli() > now)
                .min(Instant::compareTo)
                .orElse(null);
        if (after == null || before != null && !after.isAfter(before)) {
            return null;
        }
        return String.format("Ad snoozed%s, next at %s%s",
                isAutomatic ? " by Twitch" : "",
                timeFormat.apply(after),
                schedule.snoozesLeft() != null ? " (" + schedule.snoozesLeft() + " left)" : "");
    }

    private void updateOffer(List<Event> events, AdAlert alert, AdSchedule.Ad next, long now) {
        AlertState state = getState(alert.id(), next);
        boolean canSnooze = alert.isEnabled() && (alert.left() == null || alert.left() > 0);
        if (!canSnooze || state.isDone || !alert.id().equals(offeredAlertId) || state.offers == 0) {
            withdraw(events);
        }
        if (canSnooze && !state.isDone && offerId == null && pending == null && state.offers < MAX_OFFERS) {
            state.offers++;
            offerId = String.valueOf(lastNumber.incrementAndGet());
            offeredAlertId = alert.id();
            events.add(new Offer(offerId, getOfferText(next, now), getOfferLabel(alert)));
        }
    }

    private AlertState getState(String alertId, AdSchedule.Ad next) {
        AlertState state = alerts.get(alertId);
        if (state == null || next != null && state.adAt != null && !isSameAd(state.adAt, next.at())) {
            state = new AlertState();
            alerts.put(alertId, state);
        }
        if (state.adAt == null && next != null) {
            state.adAt = next.at();
        }
        return state;
    }

    private static boolean isSameAd(Instant a, Instant b) {
        return Math.abs(a.toEpochMilli() - b.toEpochMilli()) < SAME_AD_TOLERANCE;
    }

    private static String getOfferText(AdSchedule.Ad next, long now) {
        if (next == null || next.at().toEpochMilli() <= now) {
            return "Ad soon";
        }
        return "Ad in " + NextAd.seconds(next.at().toEpochMilli() - now)
                + (next.seconds() > 0 ? " (" + next.seconds() + "s long)" : "");
    }

    private static String getOfferLabel(AdAlert alert) {
        if (alert.left() == null) {
            return "Snooze";
        }
        return alert.max() != null
                ? String.format("Snooze %d/%d", alert.left(), alert.max())
                : String.format("Snooze (%d left)", alert.left());
    }

    private void withdraw(List<Event> events) {
        if (offerId != null) {
            events.add(new Withdraw(offerId));
            offerId = null;
            offeredAlertId = null;
        }
    }

    /**
     * The user clicked on an offer.
     *
     * @param clickedOfferId The offer
     * @param now The current time
     * @return What to send to the extension, or null if the click doesn't count
     */
    Request click(String clickedOfferId, long now) {
        if (offerId == null || !offerId.equals(clickedOfferId)) {
            return null;
        }
        AlertState state = alerts.get(offeredAlertId);
        state.isDone = true;
        pending = new Pending(lastNumber.incrementAndGet(), now + RESULT_TIMEOUT,
                state.adAt != null ? state.adAt : knownAdAt);
        Request request = new Request(offeredAlertId, pending.number);
        offerId = null;
        offeredAlertId = null;
        return request;
    }

    /**
     * @param now The current time
     * @return What to show
     */
    List<Event> tick(long now) {
        return pending != null && now >= pending.until ? notConfirmed() : List.of();
    }

    private List<Event> notConfirmed() {
        pending = null;
        return List.of(new Info("Could not confirm that the ad was snoozed"));
    }

    /**
     * @return What to show
     */
    List<Event> adStarted() {
        List<Event> events = new ArrayList<>();
        withdraw(events);
        if (pending != null) {
            events.addAll(notConfirmed());
        }
        alerts.values().forEach(state -> state.isDone = true);
        outdatedAlertId = shownAlertId;
        return events;
    }

    /**
     * Mod view can't be read anymore. A click still waits for its result.
     *
     * @return What to show
     */
    List<Event> disconnected() {
        List<Event> events = new ArrayList<>();
        withdraw(events);
        hasPage = false;
        update = null;
        knownAdAt = null;
        return events;
    }

    /**
     * The button was not pressed for the last click.
     *
     * @return What to show
     */
    List<Event> notSent() {
        if (pending == null) {
            return List.of();
        }
        pending = null;
        return List.of(new Info("Could not snooze the ad, Twitch's Snooze button isn't available"));
    }

}
