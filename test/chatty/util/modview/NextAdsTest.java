
package chatty.util.modview;

import chatty.util.api.pointsfeed.AdStart;
import chatty.util.modview.NextAd.Kind;
import java.util.ArrayList;
import java.util.List;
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
        assertEquals("Ad ends in 51s", text());
        ads.adStarted(CHANNEL, new AdStart(60, "1798595900"), NOW);
        assertEquals("Ad ends in 1m 0s", text());
        ads.adStarted(CHANNEL, new AdStart(50, null), NOW);
        assertEquals("Ad ends in 50s", text());
        ads.adStarted(CHANNEL, new AdStart(40, "x"), NOW);
        assertEquals("Ad ends in 40s", text());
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
        ads.message(new ModViewMessage(ModViewMessage.Type.CLOSED, CHANNEL, 0, null, null, null, null), NOW);
        assertFalse(ads.shouldAutoOpen(CHANNEL, NOW, 5000, true));
    }

    private String text() {
        return ads.display(CHANNEL, NOW, true, true).text();
    }

    private void access(Boolean access, long now) {
        ads.message(NextAdTest.tab(1, access, null, null), now);
    }

}
