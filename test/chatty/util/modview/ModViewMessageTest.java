
package chatty.util.modview;

import java.time.Instant;
import java.util.List;
import static org.junit.Assert.*;
import org.junit.Test;

public class ModViewMessageTest {

    @Test
    public void test_decode_fullTab_readsEverything() {
        ModViewMessage m = ModViewMessage.decode("""
            {"type":"tab","channel":"example","page":1798596593308,"access":true,
             "loaded":{"ads":[{"at":"2026-12-30T02:04:47Z","seconds":120}],"snooze":{}},
             "update":{"kind":"AutoSnooze","ads":[{"at":"2026-12-30T02:09:47Z","seconds":90}],
                       "snooze":{"left":2,"max":3,"nextAt":"2026-12-30T03:04:48Z"}}}""");
        assertEquals(ModViewMessage.Type.TAB, m.type());
        assertEquals("example", m.channel());
        assertEquals(1798596593308L, m.page());
        assertEquals(true, m.access());
        assertEquals(new AdSchedule(null, List.of(new AdSchedule.Ad(Instant.parse("2026-12-30T02:04:47Z"), 120)),
                null, null, null), m.loaded());
        assertEquals(new AdSchedule("AutoSnooze", List.of(new AdSchedule.Ad(Instant.parse("2026-12-30T02:09:47Z"), 90)),
                2, 3, Instant.parse("2026-12-30T03:04:48Z")), m.update());
    }

    @Test
    public void test_decode_missingAndEmptyAds_areDifferent() {
        ModViewMessage m = ModViewMessage.decode(tab("\"loaded\":{\"ads\":[]},\"update\":{\"kind\":\"Reminder\"}"));
        assertEquals(List.of(), m.loaded().ads());
        assertNull(m.update().ads());
    }

    @Test
    public void test_decode_nothingKnown_givesNulls() {
        ModViewMessage m = ModViewMessage.decode(tab("\"access\":null,\"loaded\":null,\"update\":null"));
        assertNull(m.access());
        assertNull(m.loaded());
        assertNull(m.update());
    }

    @Test
    public void test_decode_badDate_leavesScheduleUnknown() {
        // An unreadable ad must not look like "no ads planned"
        ModViewMessage m = ModViewMessage.decode(tab("\"update\":{\"ads\":[{\"at\":\"soon\",\"seconds\":120}]}"));
        assertNull(m.update().ads());
    }

    @Test
    public void test_decode_wrongTypes_areUnknown() {
        ModViewMessage m = ModViewMessage.decode(tab("\"access\":\"yes\",\"loaded\":[1],"
                + "\"update\":{\"kind\":5,\"ads\":\"x\",\"snooze\":{\"left\":\"2\",\"max\":-1,\"nextAt\":7}}"));
        assertNull(m.access());
        assertNull(m.loaded());
        assertEquals(new AdSchedule(null, null, null, null, null), m.update());
    }

    @Test
    public void test_decode_badChannel_isInvalid() {
        for (String channel : new String[]{"", "Example", "a/b", "a b", "a".repeat(26)}) {
            assertNull(channel, ModViewMessage.decode("{\"type\":\"closed\",\"channel\":\"" + channel + "\"}"));
        }
        assertNull(ModViewMessage.decode("{\"type\":\"closed\"}"));
        assertNull(ModViewMessage.decode("{\"type\":\"closed\",\"channel\":5}"));
    }

    @Test
    public void test_decode_otherTypes() {
        assertEquals(ModViewMessage.Type.CLOSED,
                ModViewMessage.decode("{\"type\":\"closed\",\"channel\":\"example\"}").type());
        assertEquals(ModViewMessage.Type.PING, ModViewMessage.decode("{\"type\":\"ping\"}").type());
        assertEquals("abc", ModViewMessage.decode("{\"type\":\"hello\",\"version\":1,\"code\":\"abc\"}").code());
    }

    @Test
    public void test_decode_invalid_givesNull() {
        for (String json : new String[]{null, "", "{", "[]", "5", "{}", "{\"type\":\"snooze\"}", "{\"type\":3}",
            "{\"type\":\"hello\",\"version\":2,\"code\":\"abc\"}", "{\"type\":\"hello\",\"version\":1}",
            "{\"type\":\"tab\",\"channel\":\"example\"}"}) {
            assertNull(json, ModViewMessage.decode(json));
        }
    }

    @Test
    public void test_decode_alert_readsEverything() {
        assertEquals(new AdAlert("a-1", 2, 3, true),
                alert("{\"id\":\"a-1\",\"left\":2,\"max\":3,\"enabled\":true}"));
        assertEquals(new AdAlert("a-1", null, null, false), alert("{\"id\":\"a-1\"}"));
        assertEquals(new AdAlert("a-1", null, null, false),
                alert("{\"id\":\"a-1\",\"left\":\"2\",\"max\":-1,\"enabled\":\"true\"}"));
        assertEquals(100, alert("{\"id\":\"" + "a".repeat(100) + "\"}").id().length());
    }

    @Test
    public void test_decode_alertMissingOrInvalid_isNone() {
        assertNull(ModViewMessage.decode(tab("\"access\":true")).alert());
        for (String alert : new String[]{"null", "5", "[]", "{}", "{\"id\":5}", "{\"id\":\"\"}",
            "{\"id\":\"" + "a".repeat(101) + "\"}"}) {
            assertNull(alert, alert(alert));
        }
    }

    @Test
    public void test_decode_snoozeResult() {
        ModViewMessage m = ModViewMessage.decode(snooze("7", "\"pressed\""));
        assertEquals(ModViewMessage.Type.SNOOZE, m.type());
        assertEquals("example", m.channel());
        assertEquals(7, m.request());
        assertEquals(ModViewMessage.SnoozeResult.PRESSED, m.result());
        assertEquals(ModViewMessage.SnoozeResult.UNAVAILABLE,
                ModViewMessage.decode(snooze("7", "\"unavailable\"")).result());
        assertEquals(ModViewMessage.SnoozeResult.UNKNOWN,
                ModViewMessage.decode(snooze("7", "\"unknown\"")).result());
    }

    @Test
    public void test_decode_snoozeInvalid_givesNull() {
        assertNull(ModViewMessage.decode(snooze("7", "\"done\"")));
        assertNull(ModViewMessage.decode(snooze("7", "null")));
        assertNull(ModViewMessage.decode(snooze("\"7\"", "\"pressed\"")));
        assertNull(ModViewMessage.decode(snooze("7", "\"pressed\"").replace("example", "a/b")));
    }

    private static AdAlert alert(String alert) {
        return ModViewMessage.decode(tab("\"alert\":" + alert)).alert();
    }

    private static String snooze(String request, String result) {
        return "{\"type\":\"snooze\",\"channel\":\"example\",\"request\":" + request + ",\"result\":" + result + "}";
    }

    @Test
    public void test_toString_hasNoCode() {
        assertFalse(ModViewMessage.decode("{\"type\":\"hello\",\"version\":1,\"code\":\"abc\"}")
                .toString().contains("abc"));
    }

    private static String tab(String content) {
        return "{\"type\":\"tab\",\"channel\":\"example\",\"page\":1," + content + "}";
    }

    @Test
    public void test_withoutAlert_keepsTheRest() {
        AdSchedule loaded = new AdSchedule("Loaded", null, 3, 3, null);
        ModViewMessage message = new ModViewMessage(ModViewMessage.Type.TAB, "abc", 5, true,
                loaded, null, new AdAlert("a", 3, 3, true), null, 0, null);

        assertEquals(new ModViewMessage(ModViewMessage.Type.TAB, "abc", 5, true,
                loaded, null, null, null, 0, null), message.withoutAlert());
    }

}
