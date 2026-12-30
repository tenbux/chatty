
package chatty.util.modview;

import java.time.Instant;
import java.util.List;

/**
 * One copy of a channel's ad schedule, as mod view holds it.
 *
 * @param kind What caused an update, or null if unknown or not an update
 * @param ads The planned ads, empty if none are planned, or null if the copy
 * doesn't say
 * @param snoozesLeft How often the next ad can still be snoozed, or null if
 * unknown
 * @param snoozesMax The highest possible number of snoozes, or null if unknown
 * @param nextSnoozeAt When a snooze is given back, or null if unknown
 */
public record AdSchedule(String kind, List<Ad> ads, Integer snoozesLeft, Integer snoozesMax, Instant nextSnoozeAt) {

    /**
     * @param at When the ad is planned to start
     * @param seconds The length of the ad, or 0 if unknown
     */
    public record Ad(Instant at, int seconds) { }

}
