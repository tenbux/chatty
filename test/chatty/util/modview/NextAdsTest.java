
package chatty.util.modview;

import chatty.util.api.pointsfeed.AdStart;
import chatty.util.modview.NextAd.Kind;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.Assert.*;
import org.junit.Test;

public class NextAdsTest {

    private static final String CHANNEL = "example";
    private static final long NOW = 1798596000000L;

    private final List<List<String>> changes = new ArrayList<>();
    private final NextAds ads = new NextAds(List.of("other"), changes::add);

    @Test
    public void test_noAccess_isRememberedUntilAccess() {
        access(false, NOW);
        access(false, NOW + 40000);
        access(false, NOW + 60000);
        access(false, NOW + 80000);
        assertEquals("reported once", List.of(List.of("other", CHANNEL)), changes);
        assertFalse(ads.hasAccess(CHANNEL));
        ads.connectionLost();
        assertEquals(Kind.NONE, ads.display(CHANNEL, NOW + 80000, true, true).kind());
        access(true, NOW + 90000);
        assertEquals(List.of("other"), changes.get(1));
        assertTrue(ads.hasAccess(CHANNEL));
    }

    @Test
    public void test_resetAccess_showsButtonAgain() {
        assertEquals(Kind.NONE, ads.display("other", NOW, true, true).kind());
        ads.resetAccess("other");
        assertEquals(Kind.OPEN_BUTTON, ads.display("other", NOW, true, true).kind());
        assertEquals(List.of(List.of()), changes);
    }

    @Test
    public void test_connectionLost_affectsAllChannels() {
        access(true, NOW);
        assertEquals(Kind.NONE, ads.display(CHANNEL, NOW, true, true).kind());
        ads.connectionLost();
        assertEquals(Kind.OPEN_BUTTON, ads.display(CHANNEL, NOW, true, true).kind());
    }

    @Test
    public void test_adStarted_usesServerTimeIfPlausible() {
        ads.adStarted(CHANNEL, new AdStart(60, "1798595990.5"), NOW);
        assertEquals("Ad ends 0:51", text());
        ads.adStarted(CHANNEL, new AdStart(60, "1798595900"), NOW);
        assertEquals("Ad ends 1:00", text());
        ads.adStarted(CHANNEL, new AdStart(50, null), NOW);
        assertEquals("Ad ends 0:50", text());
        ads.adStarted(CHANNEL, new AdStart(40, "x"), NOW);
        assertEquals("Ad ends 0:40", text());
    }

    @Test
    public void test_autoOpen_oncePerStream() {
        assertTrue(ads.shouldAutoOpen(CHANNEL, NOW, 5000, true));
        assertFalse(ads.shouldAutoOpen(CHANNEL, NOW, 5000, true));
        assertTrue(ads.shouldAutoOpen(CHANNEL, NOW, 6000, true));
    }

    @Test
    public void test_autoOpen_notModeratorOrUnknownTime_isTriedAgain() {
        assertFalse(ads.shouldAutoOpen(CHANNEL, NOW, 5000, false));
        assertFalse(ads.shouldAutoOpen(CHANNEL, NOW, -1, true));
        assertTrue(ads.shouldAutoOpen(CHANNEL, NOW, 5000, true));
    }

    @Test
    public void test_autoOpen_noAccess_isNever() {
        assertFalse(ads.shouldAutoOpen("other", NOW, 5000, true));
    }

    @Test
    public void test_autoOpen_tabWasOpen_isNotOpenedAfterClosing() {
        access(true, NOW);
        assertFalse(ads.shouldAutoOpen(CHANNEL, NOW, 5000, true));
        ads.message(new ModViewMessage(ModViewMessage.Type.CLOSED, CHANNEL, 0, null, null, null,
                null, null, 0, null), NOW);
        assertFalse(ads.shouldAutoOpen(CHANNEL, NOW, 5000, true));
    }

    @Test
    public void test_snooze_isKeptPerChannel() {
        String offer = offer(CHANNEL);
        String other = offer("other");
        assertNull(ads.clickSnooze(CHANNEL, other, NOW));
        assertNull(ads.clickSnooze("unknown", offer, NOW));
        assertEquals("a", ads.clickSnooze(CHANNEL, offer, NOW).alertId());
        assertEquals(Map.of(), ads.tickSnooze(NOW + 9999));
        assertEquals(Set.of(CHANNEL), ads.tickSnooze(NOW + 10000).keySet());
        assertEquals(Map.of("other", List.of(new AdSnooze.Withdraw(other))), ads.connectionLost());
    }

    @Test
    public void test_snooze_requestNumbers_differBetweenChannels() {
        // The extension ignores a number it already had, whatever the channel
        assertNotEquals(ads.clickSnooze(CHANNEL, offer(CHANNEL), NOW).number(),
                ads.clickSnooze("other", offer("other"), NOW).number());
    }

    @Test
    public void test_snooze_usesTimeOfNextAd() {
        AdSchedule schedule = new AdSchedule(null,
                List.of(new AdSchedule.Ad(Instant.ofEpochMilli(NOW + 30000), 60)), null, null, null);
        AdSnooze.Offer offer = (AdSnooze.Offer) ads.message(tab(CHANNEL, schedule), NOW).get(0);
        assertEquals("Ad in 30s (60s long)", offer.text());
        assertEquals(List.of(new AdSnooze.Withdraw(offer.offerId())),
                ads.adStarted(CHANNEL, new AdStart(60, null), NOW + 30000));
    }

    @Test
    public void test_snooze_notSentAndResult_areReported() {
        ads.clickSnooze(CHANNEL, offer(CHANNEL), NOW);
        assertEquals(1, ads.snoozeNotSent(CHANNEL).size());
        int number = ads.clickSnooze("other", offer("other"), NOW).number();
        assertEquals(1, ads.message(new ModViewMessage(ModViewMessage.Type.SNOOZE, "other", 0, null, null, null,
                null, null, number, ModViewMessage.SnoozeResult.UNAVAILABLE), NOW).size());
    }

    private String offer(String channel) {
        return ((AdSnooze.Offer) ads.message(tab(channel, null), NOW).get(0)).offerId();
    }

    private static ModViewMessage tab(String channel, AdSchedule loaded) {
        return new ModViewMessage(ModViewMessage.Type.TAB, channel, 1, true, loaded, null,
                new AdAlert("a", 3, 3, true), null, 0, null);
    }

    private String text() {
        return ads.display(CHANNEL, NOW, true, true).text();
    }

    private void access(Boolean access, long now) {
        ads.message(NextAdTest.tab(1, access, null, null), now);
    }

}
