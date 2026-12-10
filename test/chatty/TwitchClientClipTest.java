package chatty;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Twitch's Create Clip endpoint only accepts a duration of 5 to 60 seconds,
 * so out-of-range values must be rejected before a request is sent.
 */
public class TwitchClientClipTest {

    @Test
    public void test_isValidClipDuration_outOfRange_false() {
        assertFalse(TwitchClient.isValidClipDuration(4));
        assertFalse(TwitchClient.isValidClipDuration(61));
        assertFalse(TwitchClient.isValidClipDuration(-1));
    }

    @Test
    public void test_parseClipDuration_overflowingNumber_invalid() {
        assertEquals(-1, TwitchClient.parseClipDuration("99999999999999999999"));
    }

    @Test
    public void test_parseClipDuration_secondsAndMinutes_parsed() {
        assertEquals(30, TwitchClient.parseClipDuration("30"));
        assertEquals(120, TwitchClient.parseClipDuration("2m"));
        assertEquals(-1, TwitchClient.parseClipDuration(null));
    }

    @Test
    public void test_isValidClipDuration_inRange_true() {
        assertTrue(TwitchClient.isValidClipDuration(5));
        assertTrue(TwitchClient.isValidClipDuration(30));
        assertTrue(TwitchClient.isValidClipDuration(60));
    }

}
