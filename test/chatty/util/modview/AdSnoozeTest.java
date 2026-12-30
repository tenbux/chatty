
package chatty.util.modview;

import chatty.util.modview.AdSnooze.Event;
import chatty.util.modview.AdSnooze.Info;
import chatty.util.modview.AdSnooze.Offer;
import chatty.util.modview.AdSnooze.Request;
import chatty.util.modview.AdSnooze.Withdraw;
import chatty.util.modview.ModViewMessage.SnoozeResult;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import static org.junit.Assert.*;
import org.junit.Test;

public class AdSnoozeTest {

    private static final long SECOND = 1000;
    private static final long NOW = Instant.parse("2026-12-30T02:00:00Z").toEpochMilli();
    private static final long AD = NOW + 58 * SECOND;
    // Five minutes later, shown as 9:05 PM
    private static final long LATER = AD + 300 * SECOND;

    private static final String SNOOZED = "Ad snoozed, next at 9:05 PM (2 left)";
    private static final String UNAVAILABLE = "Could not snooze the ad, Twitch's Snooze button isn't available";
    private static final String NOT_CONFIRMED = "Could not confirm that the ad was snoozed";

    private final AdSnooze snooze = new AdSnooze(new NextAd(Locale.US, ZoneId.of("America/New_York"))::time);
    private long page = 1;

    //--------------------------
    // Offer
    //--------------------------

    @Test
    public void test_alert_new_isOffered() {
        assertOffer("Ad in 58s (120s long)", "Snooze 3/3", show(alert("a"), AD, NOW));
    }

    @Test
    public void test_alert_unknownParts_areLeftOut() {
        assertOffer("Ad in 58s", "Snooze 3/3",
                snooze.message(tab(alert("a"), null), new AdSchedule.Ad(Instant.ofEpochMilli(AD), 0), NOW));
        assertOffer("Ad soon", "Snooze",
                new AdSnooze(Instant::toString).message(tab(new AdAlert("a", null, null, true), null), null, NOW));
    }

    @Test
    public void test_alert_unknownMax_showsCountLeft() {
        assertOffer("Ad in 58s (120s long)", "Snooze (3 left)", show(new AdAlert("a", 3, null, true), AD, NOW));
    }

    @Test
    public void test_alert_noneLeft_isNotOffered() {
        assertNothing(show(new AdAlert("a", 0, 3, true), AD, NOW));
        assertNothing(show(new AdAlert("b", 3, 3, false), AD, NOW));
    }

    @Test
    public void test_alert_sameAgain_isOfferedOnce() {
        offer("a");
        assertNothing(show(alert("a"), AD, NOW + SECOND));
        assertNothing(show(new AdAlert("a", 2, 3, true), AD, NOW + 2 * SECOND));
    }

    @Test
    public void test_alert_gone_isWithdrawn() {
        String offer = offer("a");
        assertEquals(List.of(new Withdraw(offer)), show(null, AD, NOW + SECOND));
        assertNothing(show(null, AD, NOW + 2 * SECOND));
        assertNull(snooze.click(offer, NOW + 2 * SECOND));
    }

    @Test
    public void test_alert_disabledOrNoneLeft_isWithdrawn() {
        assertEquals(List.of(new Withdraw(offer("a"))),
                show(new AdAlert("a", 3, 3, false), AD, NOW + SECOND));
        assertEquals(List.of(new Withdraw(offer("b"))),
                show(new AdAlert("b", 0, 3, true), AD, NOW + SECOND));
    }

    @Test
    public void test_alert_returns_isOfferedOnceMore() {
        String first = offer("a");
        show(null, AD, NOW + SECOND);
        String second = offer("a");
        assertNotEquals(first, second);
        show(null, AD, NOW + 3 * SECOND);
        assertNothing(show(alert("a"), AD, NOW + 4 * SECOND));
    }

    @Test
    public void test_alert_otherAlertOrTime_replacesOffer() {
        String first = offer("a");
        List<Event> events = show(alert("b"), AD, NOW);
        assertEquals(new Withdraw(first), events.get(0));
        String second = ((Offer) events.get(1)).offerId();
        events = show(alert("b"), LATER, NOW);
        assertEquals(new Withdraw(second), events.get(0));
        assertTrue(events.get(1) instanceof Offer);
    }

    @Test
    public void test_alert_timeBecomesKnownOrUnknown_keepsOffer() {
        String offer = ((Offer) only(snooze.message(tab(alert("a"), null), null, NOW))).offerId();
        assertNothing(show(alert("a"), AD, NOW + SECOND));
        assertNothing(snooze.message(tab(alert("a"), null), null, NOW + 2 * SECOND));
        assertNothing(show(alert("a"), AD, NOW + 3 * SECOND));
        assertNotNull(snooze.click(offer, NOW + 3 * SECOND));
    }

    @Test
    public void test_alert_slightlyDifferentTime_keepsOffer() {
        offer("a");
        assertNothing(show(alert("a"), AD + 900, NOW + SECOND));
    }

    @Test
    public void test_alert_afterClick_isNotOfferedAgain() {
        Request request = click("a");
        assertNothing(show(alert("a"), AD, NOW + SECOND));
        result(request, SnoozeResult.UNAVAILABLE);
        assertNothing(show(alert("a"), AD, NOW + 2 * SECOND));
        assertNothing(show(null, AD, NOW + 3 * SECOND));
        assertNothing(show(alert("a"), AD, NOW + 4 * SECOND));
    }

    @Test
    public void test_alert_stillShownAfterSnooze_isNotOffered() {
        String offer = offer("a");
        assertEquals(List.of(new Withdraw(offer), new Info(SNOOZED)),
                update(alert("a"), "Snooze", LATER, 2, NOW + SECOND));
        assertNothing(update(alert("a"), "Snooze", LATER, 2, NOW + 2 * SECOND));
        assertNothing(update(null, "Snooze", LATER, 2, NOW + 3 * SECOND));
        // The postponed ad can keep the id
        long now = LATER - 58 * SECOND;
        assertOffer("Ad in 58s (120s long)", "Snooze 3/3", update(alert("a"), "Snooze", LATER, 2, now));
    }

    @Test
    public void test_alert_clickedThenSnoozed_isOfferedForPostponedAd() {
        // Without a known time, the click could count for the postponed ad too
        String offer = ((Offer) only(snooze.message(tab(alert("a"), null), null, NOW))).offerId();
        snooze.click(offer, NOW);
        update(null, "Snooze", LATER, 2, NOW + SECOND);
        assertTrue(only(update(alert("a"), "Snooze", LATER, 2, LATER - 58 * SECOND)) instanceof Offer);
    }

    @Test
    public void test_alert_whilePending_isNotOffered() {
        click("a");
        assertNothing(show(alert("b"), AD, NOW + SECOND));
    }

    @Test
    public void test_closedOrDisconnected_withdraws() {
        assertEquals(List.of(new Withdraw(offer("a"))), snooze.message(
                new ModViewMessage(ModViewMessage.Type.CLOSED, "example", 0, null, null, null, null, null, 0, null),
                null, NOW));
        assertEquals(List.of(new Withdraw(offer("a"))), snooze.disconnected());
        assertNothing(snooze.disconnected());
    }

    //--------------------------
    // Click
    //--------------------------

    @Test
    public void test_click_twice_sendsOneRequest() {
        String offer = offer("a");
        assertEquals("a", snooze.click(offer, NOW).alertId());
        assertNull(snooze.click(offer, NOW));
    }

    @Test
    public void test_click_oldOffer_isIgnored() {
        String old = offer("a");
        show(alert("b"), AD, NOW + SECOND);
        assertNull(snooze.click(old, NOW + SECOND));
        assertNull(snooze.click("other", NOW + SECOND));
    }

    @Test
    public void test_click_afterAdStarted_isIgnored() {
        String offer = offer("a");
        assertEquals(List.of(new Withdraw(offer)), snooze.adStarted());
        assertNull(snooze.click(offer, AD));
        // The page can still show it, and know the next time already
        assertNothing(show(alert("a"), LATER, AD + SECOND));
        assertNothing(snooze.message(tab(null, null), null, AD + 2 * SECOND));
        assertNothing(snooze.message(tab(alert("a"), null), null, AD + 3 * SECOND));
    }

    //--------------------------
    // Result
    //--------------------------

    @Test
    public void test_pending_alertGone_keepsWaiting() {
        click("a");
        assertNothing(show(null, AD, NOW + SECOND));
        assertNothing(snooze.tick(NOW + 9 * SECOND));
        assertEquals(List.of(new Info(SNOOZED)), update(null, "Snooze", LATER, 2, NOW + 9 * SECOND));
    }

    @Test
    public void test_pending_snoozeUpdate_isConfirmed() {
        Request request = click("a");
        assertNothing(result(request, SnoozeResult.PRESSED));
        assertEquals(List.of(new Info(SNOOZED)), update(alert("a"), "Snooze", LATER, 2, NOW + SECOND));
        assertNothing(snooze.tick(NOW + 60 * SECOND));
        assertNothing(update(null, "Snooze", LATER, 2, NOW + 61 * SECOND));
    }

    @Test
    public void test_pending_pressedOnly_isNotConfirmed() {
        assertNothing(result(click("a"), SnoozeResult.PRESSED));
        assertEquals(List.of(new Info(NOT_CONFIRMED)), snooze.tick(NOW + 10 * SECOND));
    }

    @Test
    public void test_pending_sameTime_isNotConfirmed() {
        click("a");
        assertNothing(update(null, "Snooze", AD, 2, NOW + SECOND));
        assertEquals(List.of(new Info(NOT_CONFIRMED)), snooze.tick(NOW + 10 * SECOND));
    }

    @Test
    public void test_pending_noEarlierTime_isConfirmed() {
        String offer = ((Offer) only(snooze.message(tab(alert("a"), null), null, NOW))).offerId();
        snooze.click(offer, NOW);
        assertEquals(List.of(new Info(SNOOZED)), update(null, "Snooze", LATER, 2, NOW + SECOND));
    }

    @Test
    public void test_pending_newTimeSeenBeforeUpdate_isConfirmed() {
        String offer = ((Offer) only(snooze.message(tab(alert("a"), null), null, NOW))).offerId();
        snooze.click(offer, NOW);
        assertNothing(show(null, LATER, NOW + SECOND));
        assertEquals(List.of(new Info(SNOOZED)), update(null, "Snooze", LATER, 2, NOW + 2 * SECOND));
    }

    @Test
    public void test_pending_10s_couldNotConfirm() {
        result(click("a"), SnoozeResult.UNKNOWN);
        assertNothing(snooze.tick(NOW + 10 * SECOND - 1));
        assertEquals(List.of(new Info(NOT_CONFIRMED)), snooze.tick(NOW + 10 * SECOND));
        assertNothing(snooze.tick(NOW + 11 * SECOND));
    }

    @Test
    public void test_pending_adStarted_couldNotConfirm() {
        click("a");
        assertEquals(List.of(new Info(NOT_CONFIRMED)), snooze.adStarted());
        assertNothing(snooze.tick(NOW + 60 * SECOND));
    }

    @Test
    public void test_pending_unavailable_isReportedAtOnce() {
        Request request = click("a");
        assertNothing(result(new Request("a", request.number() + 1), SnoozeResult.UNAVAILABLE));
        assertEquals(List.of(new Info(UNAVAILABLE)), result(request, SnoozeResult.UNAVAILABLE));
        assertNothing(result(request, SnoozeResult.UNAVAILABLE));
        assertNothing(snooze.tick(NOW + 60 * SECOND));
    }

    @Test
    public void test_pending_notSent_isReportedAtOnce() {
        click("a");
        assertEquals(List.of(new Info(UNAVAILABLE)), snooze.notSent());
        assertNothing(snooze.notSent());
        assertNothing(snooze.tick(NOW + 60 * SECOND));
    }

    @Test
    public void test_pending_autoSnooze_namesTwitch() {
        click("a");
        assertEquals(List.of(new Info("Ad snoozed by Twitch, next at 9:05 PM (2 left)")),
                update(null, "AutoSnooze", LATER, 2, NOW + SECOND));
        assertNothing(snooze.tick(NOW + 60 * SECOND));
    }

    @Test
    public void test_snooze_withoutClick_isReported() {
        show(null, AD, NOW);
        assertEquals(List.of(new Info(SNOOZED)), update(null, "Snooze", LATER, 2, NOW + SECOND));
    }

    @Test
    public void test_snooze_otherKind_isNotReported() {
        show(null, AD, NOW);
        assertNothing(update(null, "ScheduleAd", LATER, 2, NOW + SECOND));
        assertNothing(update(null, null, LATER + 300 * SECOND, 2, NOW + 2 * SECOND));
    }

    @Test
    public void test_snooze_afterTimeout_isStillReported() {
        click("a");
        snooze.tick(NOW + 10 * SECOND);
        assertEquals(List.of(new Info(SNOOZED)), update(null, "Snooze", LATER, 2, NOW + 12 * SECOND));
    }

    @Test
    public void test_snooze_firstMessage_isNotReported() {
        assertNothing(update(null, "Snooze", LATER, 2, NOW));
        assertNothing(update(null, "Snooze", LATER, 2, NOW + SECOND));
    }

    @Test
    public void test_snooze_noScheduleAtFirst_isNotReported() {
        assertNothing(snooze.message(tab(null, null), null, NOW));
        assertOffer("Ad in 58s (120s long)", "Snooze 3/3", update(alert("a"), "Snooze", AD, 2, NOW));
    }

    @Test
    public void test_snooze_afterReload_isNotReported() {
        show(null, AD, NOW);
        page = 2;
        assertNothing(update(null, "Snooze", LATER, 2, NOW + SECOND));
    }

    @Test
    public void test_snooze_afterReconnect_isNotReported() {
        show(null, AD, NOW);
        snooze.disconnected();
        assertNothing(update(null, "Snooze", LATER, 2, NOW + SECOND));
    }

    @Test
    public void test_snooze_noCount_leavesItOut() {
        show(null, AD, NOW);
        assertEquals(List.of(new Info("Ad snoozed, next at 9:05 PM")),
                update(null, "Snooze", LATER, null, NOW + SECOND));
    }

    //--------------------------
    // Helpers
    //--------------------------

    private String offer(String alertId) {
        return ((Offer) only(show(alert(alertId), AD, NOW))).offerId();
    }

    private Request click(String alertId) {
        return snooze.click(offer(alertId), NOW);
    }

    private List<Event> show(AdAlert alert, long adAt, long now) {
        return snooze.message(tab(alert, null), ad(adAt), now);
    }

    private List<Event> update(AdAlert alert, String kind, long adAt, Integer left, long now) {
        return snooze.message(tab(alert, new AdSchedule(kind, List.of(ad(adAt)), left, 3, null)), ad(adAt), now);
    }

    private List<Event> result(Request request, SnoozeResult result) {
        return snooze.message(new ModViewMessage(ModViewMessage.Type.SNOOZE, "example", 0, null, null, null,
                null, null, request.number(), result), null, NOW);
    }

    private ModViewMessage tab(AdAlert alert, AdSchedule update) {
        return new ModViewMessage(ModViewMessage.Type.TAB, "example", page, true, null, update,
                alert, null, 0, null);
    }

    private static AdAlert alert(String id) {
        return new AdAlert(id, 3, 3, true);
    }

    private static AdSchedule.Ad ad(long at) {
        return new AdSchedule.Ad(Instant.ofEpochMilli(at), 120);
    }

    private static Event only(List<Event> events) {
        assertEquals(events.toString(), 1, events.size());
        return events.get(0);
    }

    private static void assertNothing(List<Event> events) {
        assertEquals(List.of(), events);
    }

    private static void assertOffer(String text, String label, List<Event> events) {
        Offer offer = (Offer) only(events);
        assertEquals(text, offer.text());
        assertEquals(label, offer.label());
    }

}
