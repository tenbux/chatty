package chatty.gui.components;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * The countdown shown next to the input box tells the user when they can
 * chat again after a slow-mode message or a timeout.
 */
public class ChatCooldownTest {

    private final ChatCooldown c = new ChatCooldown();

    @Test
    public void test_getText_nothingPending_empty() {
        assertEquals("", c.getText(0));
    }

    @Test
    public void test_getText_slowMode_countsDown() {
        c.messageSent(0, 30);
        assertEquals("Slow 0:30", c.getText(0));
        assertEquals("Slow 0:07", c.getText(23_000));
        assertEquals("", c.getText(30_000));
    }

    @Test
    public void test_getText_partialSecond_roundsUp() {
        c.messageSent(0, 30);
        assertEquals("Slow 0:30", c.getText(400));
    }

    @Test
    public void test_getText_slowModeZero_empty() {
        c.messageSent(0, 0);
        assertEquals("", c.getText(0));
    }

    @Test
    public void test_getText_timeoutDuringSlowMode_timeoutWins() {
        c.messageSent(0, 30);
        c.timedOut(1_000, 600);
        assertEquals("Timeout 10:00", c.getText(1_000));
    }

    @Test
    public void test_timedOut_permanentBan_noCountdown() {
        c.timedOut(0, -1);
        assertEquals("", c.getText(0));
    }

    @Test
    public void test_clearSlowModeCooldown_clearsSlowOnly() {
        c.messageSent(0, 30);
        c.timedOut(0, 60);
        c.clearSlowModeCooldown();
        assertEquals("Timeout 1:00", c.getText(0));
        c.clearSlowModeCooldown();
        assertEquals("", c.getText(60_000));
    }

    @Test
    public void test_messageSent_whileTimedOut_clearsTimeout() {
        // Twitch doesn't tell non-mods when a timeout is lifted early, but a
        // message that was accepted proves it was
        c.timedOut(0, 600);
        c.messageSent(1_000, 0);
        assertEquals("", c.getText(1_000));
    }

    @Test
    public void test_getText_overAnHour_hours() {
        c.timedOut(0, 3_725);
        assertEquals("Timeout 1:02:05", c.getText(0));
    }

}
