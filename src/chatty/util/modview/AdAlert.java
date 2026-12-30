
package chatty.util.modview;

/**
 * Twitch's alert for the upcoming ad, as shown in mod view.
 *
 * @param id Identifies the alert, a postponed ad may or may not get a new one
 * @param left How often the ad can still be snoozed, or null if unknown
 * @param max The highest possible number of snoozes, or null if unknown
 * @param isEnabled Whether its Snooze button can be pressed
 */
public record AdAlert(String id, Integer left, Integer max, boolean isEnabled) { }
