
package chatty.util.modview;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * What is known about the next ad in one channel. All times are in
 * milliseconds.
 */
public class NextAd {

    private static final long SECOND = 1000;
    private static final long NO_ANSWER_TIMEOUT = 60 * SECOND;
    private static final long NO_ACCESS_DELAY = 60 * SECOND;
    // A page that is still loading has no schedule either
    private static final long NO_SCHEDULE_DELAY = 60 * SECOND;
    private static final long STARTING_DURATION = 15 * SECOND;
    // An ad can start a bit before its planned time
    private static final long EARLY_START = 30 * SECOND;

    public enum Kind { NONE, TIME, OPEN_BUTTON }

    /**
     * @param kind What to show
     * @param text The short text for it, or null if there is nothing to show
     * @param tooltip The full text, or null if there is nothing to show
     */
    public record Display(Kind kind, String text, String tooltip) {

        /**
         * @return What to show instead while the browser extension is not
         * connected
         */
        public Display withoutExtension() {
            return kind == Kind.OPEN_BUTTON ? NO_EXTENSION : this;
        }

    }

    public static final Display NOTHING = new Display(Kind.NONE, null, null);
    private static final Display OPEN_BUTTON = new Display(Kind.OPEN_BUTTON, "Ad ?",
            "Open mod view for ads (the time of the next ad is only available while it is open in the browser)");
    private static final Display NO_EXTENSION = new Display(Kind.OPEN_BUTTON, "Ad ?",
            "The browser extension isn't connected (open mod view for ads in the browser it is installed in)");
    private static final Display WAITING = new Display(Kind.TIME, "Ad ...",
            "Mod view is connected, waiting for the ad schedule");
    private static final Display NOT_PROVIDED = new Display(Kind.TIME, "Ad n/a",
            "Mod view is connected, but didn't provide the ad schedule");
    private static final Display NO_ACCESS = new Display(Kind.TIME, "Ad n/a",
            "Mod view is connected, but doesn't let you see the ad schedule");
    private static final Display NO_ADS = new Display(Kind.TIME, "No ads",
            "Mod view is connected, no upcoming ad is scheduled");

    private final DateTimeFormatter timeFormat;

    private boolean isConnected;
    private long lastAnswer;
    private long page;
    private long pageSince;
    // Whether the current page provided the planned ads, since the ones from
    // the previous page are kept until then
    private boolean isScheduleKnown;
    private AdSchedule loaded;
    private AdSchedule update;
    private boolean isAccessFalse;
    private long accessFalseSince;
    private boolean isAccessDenied;

    // null if unknown, empty if nothing is planned
    private List<AdSchedule.Ad> ads;
    private Integer snoozesLeft;
    private Integer snoozesMax;
    private Instant nextSnoozeAt;

    private long runningSince;
    private long runningUntil;

    NextAd(Locale locale, ZoneId zone) {
        timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withZone(zone);
    }

    /**
     * @param message A TAB or CLOSED message for this channel
     * @param now The current time
     */
    void update(ModViewMessage message, long now) {
        if (message.type() == ModViewMessage.Type.CLOSED || !isConnected(now)) {
            disconnected();
        }
        if (message.type() != ModViewMessage.Type.TAB) {
            return;
        }
        isConnected = true;
        lastAnswer = now;
        if (message.page() != page) {
            page = message.page();
            pageSince = now;
            isScheduleKnown = false;
            loaded = null;
            update = null;
            isAccessFalse = false;
        }
        updateAccess(message.access(), now);

        // The page keeps both copies, but only refreshes one of them, so the
        // one that changed last is the current one. If both are new, the update
        // goes last, since it can leave out what only the loaded one has.
        boolean isLoadedNew = message.loaded() != null && !Objects.equals(message.loaded(), loaded);
        boolean isUpdateNew = message.update() != null && !Objects.equals(message.update(), update);
        if (isLoadedNew) {
            loaded = message.loaded();
            apply(loaded);
        }
        if (isUpdateNew) {
            update = message.update();
            apply(update);
        }
    }

    private void updateAccess(Boolean access, long now) {
        if (!Boolean.FALSE.equals(access)) {
            isAccessFalse = false;
        }
        else if (!isAccessFalse) {
            isAccessFalse = true;
            accessFalseSince = now;
        }
        // The page can say no for a moment while it is still loading
        isAccessDenied = isAccessFalse && now - accessFalseSince >= NO_ACCESS_DELAY;
    }

    private void apply(AdSchedule schedule) {
        if ("ClearSchedule".equals(schedule.kind())) {
            ads = List.of();
            isScheduleKnown = true;
        }
        else if (schedule.ads() != null) {
            ads = schedule.ads();
            isScheduleKnown = true;
        }
        if (schedule.snoozesLeft() != null) {
            snoozesLeft = schedule.snoozesLeft();
        }
        if (schedule.snoozesMax() != null) {
            snoozesMax = schedule.snoozesMax();
        }
        if (schedule.nextSnoozeAt() != null) {
            nextSnoozeAt = schedule.nextSnoozeAt();
        }
    }

    /**
     * Forgets everything that came from mod view.
     */
    void disconnected() {
        isConnected = false;
        page = 0;
        loaded = null;
        update = null;
        isAccessFalse = false;
        isAccessDenied = false;
        ads = null;
        snoozesLeft = null;
        snoozesMax = null;
        nextSnoozeAt = null;
    }

    /**
     * @param seconds The length of the ad, or 0 if unknown
     * @param startedAt When it started
     */
    void adStarted(int seconds, long startedAt) {
        runningSince = startedAt;
        runningUntil = startedAt + seconds * SECOND;
    }

    boolean isConnected(long now) {
        return isConnected && now - lastAnswer < NO_ANSWER_TIMEOUT;
    }

    /**
     * @return true if mod view said long enough that the user may not see the
     * ad schedule
     */
    boolean isAccessDenied() {
        return isAccessDenied;
    }

    Display display(long now, boolean isLive, boolean isModerator, boolean hasAccess) {
        if (!isLive || !isModerator) {
            return NOTHING;
        }
        if (now < runningUntil) {
            long remaining = runningUntil - now;
            return new Display(Kind.TIME, "Ad ends " + clock(remaining), "Ad ends in " + seconds(remaining));
        }
        if (!isConnected(now)) {
            return hasAccess ? OPEN_BUTTON : NOTHING;
        }
        AdSchedule.Ad next = getNext(now);
        if (next == null) {
            return displayWithoutAd(now);
        }
        return new Display(Kind.TIME, shortText(next.at(), now), tooltip(next, now));
    }

    private Display displayWithoutAd(long now) {
        if (isScheduleKnown) {
            return NO_ADS;
        }
        if (now - pageSince < NO_SCHEDULE_DELAY) {
            return WAITING;
        }
        return isAccessFalse ? NO_ACCESS : NOT_PROVIDED;
    }

    /**
     * @param now The current time
     * @return The ad to count down to, or null if none is known
     */
    AdSchedule.Ad getNext(long now) {
        if (ads == null || ads.isEmpty()) {
            return null;
        }
        AdSchedule.Ad next = getNext(ads.stream(), now);
        if (next != null) {
            return next;
        }
        // The current copy is outdated, but the other one may not be
        return getNext(Stream.of(loaded, update)
                .filter(schedule -> schedule != null && schedule.ads() != null)
                .flatMap(schedule -> schedule.ads().stream()), now);
    }

    private AdSchedule.Ad getNext(Stream<AdSchedule.Ad> planned, long now) {
        return planned
                .filter(ad -> {
                    long at = ad.at().toEpochMilli();
                    return now - at < STARTING_DURATION && at > runningSince + EARLY_START;
                })
                .min(Comparator.comparing(AdSchedule.Ad::at))
                .orElse(null);
    }

    private static String shortText(Instant at, long now) {
        long remaining = at.toEpochMilli() - now;
        if (remaining <= 0) {
            return "Ad starting";
        }
        if (remaining < 60 * SECOND) {
            return "Ad " + seconds(remaining);
        }
        long minutes = remaining / (60 * SECOND);
        return minutes < 60
                ? String.format("Ad %dm", minutes)
                : String.format("Ad %dh %dm", minutes / 60, minutes % 60);
    }

    private String fullText(Instant at, long now) {
        long remaining = at.toEpochMilli() - now;
        if (remaining <= 0) {
            return "Ad starting";
        }
        if (remaining < 60 * SECOND) {
            return "Ad in " + seconds(remaining);
        }
        long minutes = remaining / (60 * SECOND);
        String in = minutes < 60
                ? minutes + " min"
                : String.format("%dh %dm", minutes / 60, minutes % 60);
        return String.format("Ad %s (in %s)", time(at), in);
    }

    private String tooltip(AdSchedule.Ad ad, long now) {
        StringBuilder result = new StringBuilder(fullText(ad.at(), now));
        if (ad.seconds() > 0) {
            result.append(", ").append(ad.seconds()).append(" seconds long");
        }
        if (snoozesLeft != null && snoozesMax != null) {
            result.append(String.format(", %d of %d snoozes left", snoozesLeft, snoozesMax));
            if (snoozesLeft < snoozesMax && nextSnoozeAt != null && nextSnoozeAt.toEpochMilli() > now) {
                result.append(", next one at ").append(time(nextSnoozeAt));
            }
        }
        return result.toString();
    }

    /**
     * @param at The time
     * @return The time of day to show
     */
    String time(Instant at) {
        // Some locales use a narrow space here that not every font has
        return timeFormat.format(at).replace('\u202F', ' ');
    }

    private static String clock(long millis) {
        long seconds = roundUp(millis);
        return String.format("%d:%02d", seconds / 60, seconds % 60);
    }

    static String seconds(long millis) {
        long seconds = roundUp(millis);
        return seconds < 60
                ? seconds + "s"
                : String.format("%dm %ds", seconds / 60, seconds % 60);
    }

    private static long roundUp(long millis) {
        // So that a countdown never shows 0
        return (millis + SECOND - 1) / SECOND;
    }

}
