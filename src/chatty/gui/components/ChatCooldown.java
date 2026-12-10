
package chatty.gui.components;

/**
 * Tracks when the local user can chat again in one channel, after sending a
 * message in slow mode or being timed out. All times are epoch milliseconds
 * supplied by the caller.
 */
public class ChatCooldown {

    private long slowModeUntil;
    private long timeoutUntil;

    /**
     * @param nowMillis The time the message was confirmed sent
     * @param slowModeSeconds The slow mode wait for the local user, 0 if
     * there is none
     */
    public void messageSent(long nowMillis, int slowModeSeconds) {
        // Twitch doesn't tell non-mods when a timeout is lifted early, but an
        // accepted message proves it was
        timeoutUntil = 0;
        if (slowModeSeconds > 0) {
            slowModeUntil = nowMillis + slowModeSeconds * 1000L;
        }
    }

    /**
     * @param nowMillis The time of the timeout
     * @param durationSeconds The timeout length, 0 or less for a permanent
     * ban (which shows no countdown)
     */
    public void timedOut(long nowMillis, long durationSeconds) {
        if (durationSeconds > 0) {
            timeoutUntil = nowMillis + durationSeconds * 1000L;
        }
    }

    public void clearSlowModeCooldown() {
        slowModeUntil = 0;
    }

    /**
     * @param nowMillis The current time
     * @return The countdown text, such as "Slow 0:23" or "Timeout 4:52", or
     * an empty String if the user can chat
     */
    public String getText(long nowMillis) {
        if (timeoutUntil > nowMillis) {
            return "Timeout " + format(timeoutUntil - nowMillis);
        }
        if (slowModeUntil > nowMillis) {
            return "Slow " + format(slowModeUntil - nowMillis);
        }
        return "";
    }

    private static String format(long millis) {
        // Round up, so it never shows 0:00 while the user still has to wait
        long seconds = (millis + 999) / 1000;
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;
        if (hours > 0) {
            return String.format("%d:%02d:%02d", hours, minutes, secs);
        }
        return String.format("%d:%02d", minutes, secs);
    }

}
