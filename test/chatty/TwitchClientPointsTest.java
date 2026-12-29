
package chatty;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TwitchClientPointsTest {

    @Test
    public void test_makePointsText_formatsCost() {
        assertEquals("SomeUser redeemed Login (5)", TwitchClient.makePointsText("SomeUser", "Login", 5));
        // The separator depends on the locale
        assertEquals("SomeUser redeemed 100% Login (" + String.format("%,d", 10000) + ")",
                TwitchClient.makePointsText("SomeUser", "100% Login", 10000));
    }

}
