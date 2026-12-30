
package chatty.util.api.pointsfeed;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class AdStartTest {

    @Test
    public void test_decode_commercial_hasLengthAndTime() {
        AdStart ad = decodeValid("{\"type\":\"commercial\",\"server_time\":1798596593.308348,\"length\":120,\"scheduled\":true}");

        assertEquals(120, ad.seconds());
        assertNotNull(ad.serverTime());
        assertEquals("Ad break started (120s)", ad.text());
    }

    @Test
    public void test_decode_differentTimes_differ() {
        AdStart first = decodeValid("{\"type\":\"commercial\",\"server_time\":1798596593.308348,\"length\":120}");
        AdStart second = decodeValid("{\"type\":\"commercial\",\"server_time\":1798596593.308349,\"length\":120}");

        assertNotEquals(first.serverTime(), second.serverTime());
    }

    @Test
    public void test_decode_lengthMissingOrNotPositive_textWithoutLength() {
        for (String length : new String[]{"", ",\"length\":0", ",\"length\":-5", ",\"length\":\"long\""}) {
            AdStart ad = decodeValid("{\"type\":\"commercial\"" + length + "}");

            assertEquals(0, ad.seconds());
            assertNull(ad.serverTime());
            assertEquals("Ad break started", ad.text());
        }
    }

    @Test
    public void test_decode_otherOrInvalid_isNull() {
        for (String text : new String[]{null, "", "not json", "[]", "{}",
            "{\"type\":\"viewcount\",\"server_time\":1798596593.3,\"viewers\":12}",
            "{\"type\":\"stream-up\",\"server_time\":1798596593}"}) {
            assertNull(AdStart.decode(text));
        }
    }

    private static AdStart decodeValid(String text) {
        AdStart ad = AdStart.decode(text);
        assertNotNull(ad);
        return ad;
    }

}
