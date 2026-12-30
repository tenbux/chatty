
package chatty.util.modview;

import chatty.util.modview.NextAd.Display;
import chatty.util.modview.NextAd.Kind;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import static org.junit.Assert.*;
import org.junit.Test;

public class NextAdTest {

    private static final long NOW = Instant.parse("2026-12-30T02:00:00Z").toEpochMilli();
    private static final long SECOND = 1000;
    private static final long MINUTE = 60 * SECOND;

    private final NextAd ad = new NextAd(Locale.US, ZoneId.of("America/New_York"));

    @Test
    public void test_display_farAway_showsTimeAndMinutes() {
        update(schedule(NOW + 12 * MINUTE + 30 * SECOND), null, NOW);
        assertTime("Ad 9:12 PM (in 12 min)", NOW);
        update(schedule(NOW + 65 * MINUTE), null, NOW);
        assertTime("Ad 10:05 PM (in 1h 5m)", NOW);
    }

    @Test
    public void test_display_lastMinute_countsDown() {
        update(schedule(NOW + MINUTE), null, NOW);
        assertTime("Ad 9:01 PM (in 1 min)", NOW);
        assertTime("Ad in 45s", NOW + 15 * SECOND);
        assertTime("Ad in 1s", NOW + 59 * SECOND + 500);
    }

    @Test
    public void test_display_timeReached_showsStarting() {
        update(schedule(NOW), null, NOW);
        assertTime("Ad starting", NOW);
        assertTime("Ad starting", NOW + 14 * SECOND);
    }

    @Test
    public void test_display_passed15s_showsNoAds() {
        update(schedule(NOW), null, NOW);
        assertEquals("No ads", display(NOW + 15 * SECOND).text());
    }

    @Test
    public void test_display_running_countsDownThenShowsNext() {
        update(schedule(NOW), null, NOW);
        ad.adStarted(92, NOW + 2 * SECOND);
        assertTime("Ad ends in 1m 32s", NOW + 2 * SECOND);
        update(schedule(NOW), update("ScheduleAd", NOW + 30 * MINUTE), NOW + 3 * SECOND);
        assertTime("Ad ends in 45s", NOW + 49 * SECOND);
        update(schedule(NOW), update("ScheduleAd", NOW + 30 * MINUTE), NOW + 90 * SECOND);
        assertTime("Ad 9:30 PM (in 28 min)", NOW + 94 * SECOND);
    }

    @Test
    public void test_display_runningWithoutConnection_countsDown() {
        ad.adStarted(60, NOW);
        assertTime("Ad ends in 1m 0s", NOW);
        assertEquals(Kind.OPEN_BUTTON, display(NOW + MINUTE).kind());
    }

    @Test
    public void test_adStarted_unknownLength_endsStarting() {
        update(schedule(NOW), null, NOW);
        ad.adStarted(0, NOW + SECOND);
        assertEquals("No ads", display(NOW + SECOND).text());
    }

    @Test
    public void test_display_otherPlannedAds_showsNextOne() {
        update(new AdSchedule(null, List.of(
                new AdSchedule.Ad(Instant.ofEpochMilli(NOW + 30 * MINUTE), 60),
                new AdSchedule.Ad(Instant.ofEpochMilli(NOW + 10 * MINUTE), 60)), null, null, null), null, NOW);
        assertTime("Ad 9:10 PM (in 10 min)", NOW);
    }

    @Test
    public void test_display_text_isShort() {
        assertEquals("Ad 1h 5m", textBefore(65 * MINUTE));
        assertEquals("Ad 12m", textBefore(12 * MINUTE));
        assertEquals("Ad 1m", textBefore(MINUTE));
        assertEquals("Ad 45s", textBefore(45 * SECOND));
        assertEquals("Ad starting", textBefore(0));
    }

    @Test
    public void test_display_adRunning_textIsShort() {
        ad.adStarted(92, NOW);
        assertEquals("Ad ends 1:32", display(NOW).text());
        assertEquals("Ad ends 1:05", display(NOW + 27 * SECOND).text());
        assertEquals("Ad ends 0:09", display(NOW + 83 * SECOND).text());
    }

    @Test
    public void test_display_notConnected_showsButton() {
        Display display = display(NOW);
        assertEquals(Kind.OPEN_BUTTON, display.kind());
        assertEquals("Ad ?", display.text());
        assertTrue(display.tooltip().startsWith("Open mod view for ads"));
    }

    @Test
    public void test_display_noAccessOrOfflineOrNoModerator_showsNothing() {
        assertEquals(Kind.NONE, ad.display(NOW, true, true, false).kind());
        assertEquals(Kind.NONE, ad.display(NOW, false, true, true).kind());
        assertEquals(Kind.NONE, ad.display(NOW, true, false, true).kind());
        update(schedule(NOW + MINUTE), null, NOW);
        assertEquals(Kind.NONE, ad.display(NOW, false, true, true).kind());
        assertEquals(Kind.NONE, ad.display(NOW, true, false, true).kind());
    }

    @Test
    public void test_display_noAnswerFor60s_showsButton() {
        update(schedule(NOW + 30 * MINUTE), null, NOW);
        assertEquals(Kind.TIME, display(NOW + 59 * SECOND).kind());
        assertEquals(Kind.OPEN_BUTTON, display(NOW + MINUTE).kind());
        update(null, null, NOW + 2 * MINUTE);
        assertEquals("forgets the old time", "Ad ...", display(NOW + 2 * MINUTE).text());
    }

    @Test
    public void test_closedOrDisconnected_showsButton() {
        update(schedule(NOW + 30 * MINUTE), null, NOW);
        ad.update(new ModViewMessage(ModViewMessage.Type.CLOSED, "example", 0, null, null, null, null, null, 0, null), NOW);
        assertEquals(Kind.OPEN_BUTTON, display(NOW).kind());
        update(schedule(NOW + 30 * MINUTE), null, NOW);
        assertEquals("same content counts again", Kind.TIME, display(NOW).kind());
        ad.disconnected();
        assertEquals(Kind.OPEN_BUTTON, display(NOW).kind());
    }

    @Test
    public void test_update_bothNew_updateWins() {
        update(schedule(NOW + 5 * MINUTE), update("AutoSnooze", NOW + 10 * MINUTE), NOW);
        assertTime("Ad 9:10 PM (in 10 min)", NOW);
    }

    @Test
    public void test_update_outdatedLoadedCopy_isIgnored() {
        update(schedule(NOW + 5 * MINUTE), null, NOW);
        update(schedule(NOW + 5 * MINUTE), update("Snooze", NOW + 10 * MINUTE), NOW);
        update(schedule(NOW + 5 * MINUTE), update("Snooze", NOW + 10 * MINUTE), NOW);
        assertTime("Ad 9:10 PM (in 10 min)", NOW);
    }

    @Test
    public void test_update_loadedCopyRefreshed_wins() {
        update(schedule(NOW + 5 * MINUTE), update("Snooze", NOW + 10 * MINUTE), NOW);
        update(schedule(NOW + 20 * MINUTE), update("Snooze", NOW + 10 * MINUTE), NOW);
        assertTime("Ad 9:20 PM (in 20 min)", NOW);
    }

    @Test
    public void test_update_passedWhileLoadedAhead_usesLoaded() {
        update(schedule(NOW + 20 * MINUTE), update("Snooze", NOW - MINUTE), NOW);
        assertTime("Ad 9:20 PM (in 20 min)", NOW);
    }

    @Test
    public void test_update_copyMissingForAWhile_isNotNew() {
        update(schedule(NOW + 5 * MINUTE), update("Snooze", NOW + 10 * MINUTE), NOW);
        update(null, update("Snooze", NOW + 10 * MINUTE), NOW);
        update(schedule(NOW + 5 * MINUTE), update("Snooze", NOW + 10 * MINUTE), NOW);
        assertTime("Ad 9:10 PM (in 10 min)", NOW);
    }

    @Test
    public void test_update_missingAds_keepsTime() {
        update(schedule(NOW + 5 * MINUTE), null, NOW);
        update(schedule(NOW + 5 * MINUTE), new AdSchedule("Reminder", null, 1, 3, null), NOW);
        assertTime("Ad 9:05 PM (in 5 min)", NOW);
        assertEquals("120 seconds long, 1 of 3 snoozes left", details());
    }

    @Test
    public void test_update_bothNewAndUpdateMissesData_usesLoaded() {
        AdSchedule loaded = new AdSchedule(null, schedule(NOW + 5 * MINUTE).ads(), 2, 3, null);
        update(loaded, new AdSchedule("Reminder", null, null, null, null), NOW);
        assertTime("Ad 9:05 PM (in 5 min)", NOW);
        assertEquals("120 seconds long, 2 of 3 snoozes left", details());
    }

    @Test
    public void test_update_bothNewAndUpdateClears_showsNoAds() {
        update(schedule(NOW + 5 * MINUTE), new AdSchedule("ClearSchedule", null, null, null, null), NOW);
        assertEquals("No ads", display(NOW).text());
    }

    @Test
    public void test_update_emptyAdsOrClear_showsNoAds() {
        update(schedule(NOW + 5 * MINUTE), null, NOW);
        update(schedule(NOW + 5 * MINUTE), new AdSchedule("Other", List.of(), null, null, null), NOW);
        assertEquals("No ads", display(NOW).text());
        update(schedule(NOW + 5 * MINUTE), update("ScheduleAd", NOW + 6 * MINUTE), NOW);
        assertEquals(Kind.TIME, display(NOW).kind());
        update(schedule(NOW + 5 * MINUTE), new AdSchedule("ClearSchedule", null, null, null, null), NOW);
        assertEquals("No ads", display(NOW).text());
    }

    @Test
    public void test_update_newPage_keepsTimeUntilKnown() {
        update(schedule(NOW + 5 * MINUTE), update("Snooze", NOW + 10 * MINUTE), NOW);
        ad.update(tab(2, true, null, null), NOW);
        assertTime("Ad 9:10 PM (in 10 min)", NOW);
        // Same content as before, but from the new page
        ad.update(tab(2, true, schedule(NOW + 5 * MINUTE), null), NOW);
        assertTime("Ad 9:05 PM (in 5 min)", NOW);
    }

    @Test
    public void test_tooltip_nextSnooze_onlyIfAheadAndMissing() {
        Instant back = Instant.ofEpochMilli(NOW + 64 * MINUTE);
        assertEquals("120 seconds long", tooltip(null, null, null));
        assertEquals("120 seconds long, 2 of 3 snoozes left, next one at 10:04 PM", tooltip(2, 3, back));
        assertEquals("120 seconds long, 3 of 3 snoozes left", tooltip(3, 3, back));
        assertEquals("120 seconds long, 1 of 3 snoozes left", tooltip(1, 3, Instant.ofEpochMilli(NOW)));
    }

    @Test
    public void test_access_falseFor60s_isDenied() {
        ad.update(tab(1, false, null, null), NOW);
        ad.update(tab(1, false, null, null), NOW + 40 * SECOND);
        assertFalse(ad.isAccessDenied());
        ad.update(tab(1, false, null, null), NOW + 60 * SECOND);
        assertTrue(ad.isAccessDenied());
    }

    @Test
    public void test_access_falseBriefly_isNotRemembered() {
        for (Boolean between : new Boolean[]{true, null}) {
            ad.update(tab(1, false, null, null), NOW);
            ad.update(tab(1, between, null, null), NOW + 30 * SECOND);
            ad.update(tab(1, false, null, null), NOW + 61 * SECOND);
            assertFalse(ad.isAccessDenied());
            ad.disconnected();
        }
        ad.update(tab(1, false, null, null), NOW);
        ad.update(tab(2, false, null, null), NOW + 40 * SECOND);
        ad.update(tab(2, false, null, null), NOW + 70 * SECOND);
        assertFalse("new page", ad.isAccessDenied());
    }

    @Test
    public void test_display_noSchedule_waitsThenShowsNotAvailable() {
        update(null, null, NOW);
        update(null, null, NOW + 40 * SECOND);
        assertLabel("Ad ...", "Mod view is connected, waiting for the ad schedule", NOW + 59 * SECOND);
        assertLabel("Ad n/a", "Mod view is connected, but didn't provide the ad schedule", NOW + 60 * SECOND);
        assertEquals(Kind.NONE, ad.display(NOW + 60 * SECOND, false, true, true).kind());
        assertEquals(Kind.NONE, ad.display(NOW + 60 * SECOND, true, false, true).kind());
        update(null, update("ScheduleAd", NOW + 30 * MINUTE), NOW + 80 * SECOND);
        assertTime("Ad 9:30 PM (in 28 min)", NOW + 80 * SECOND);
    }

    @Test
    public void test_display_emptyOrPartialSchedule_onlyEmptyListIsNoAds() {
        update(new AdSchedule(null, List.of(), null, null, null), null, NOW);
        assertLabel("No ads", "Mod view is connected, no upcoming ad is scheduled", NOW);
        ad.disconnected();
        AdSchedule onlySnoozes = new AdSchedule("SnoozeBankUpdate", null, 1, 3, null);
        update(null, onlySnoozes, NOW);
        update(null, onlySnoozes, NOW + 40 * SECOND);
        assertEquals("Ad n/a", display(NOW + 60 * SECOND).text());
    }

    @Test
    public void test_display_noScheduleOnNewPage_waitsAgain() {
        ad.update(tab(1, true, null, null), NOW);
        ad.update(tab(2, true, null, null), NOW + 40 * SECOND);
        assertEquals("Ad ...", display(NOW + 60 * SECOND).text());
        ad.update(tab(2, true, null, null), NOW + 80 * SECOND);
        assertEquals("Ad n/a", display(NOW + 100 * SECOND).text());
    }

    @Test
    public void test_display_noScheduleAfterReload_showsOldTimeThenNotAvailable() {
        ad.update(tab(1, true, schedule(NOW + 30 * SECOND), null), NOW);
        ad.update(tab(2, true, null, null), NOW + 10 * SECOND);
        assertTime("Ad in 20s", NOW + 10 * SECOND);
        ad.update(tab(2, true, null, null), NOW + 50 * SECOND);
        assertEquals("Ad n/a", display(NOW + 70 * SECOND).text());
    }

    @Test
    public void test_display_connectedWithoutAccess_saysSo() {
        ad.update(tab(1, false, null, null), NOW);
        ad.update(tab(1, false, null, null), NOW + 40 * SECOND);
        assertEquals("Ad ...", display(NOW + 59 * SECOND).text());
        assertLabel("Ad n/a", "Mod view is connected, but doesn't let you see the ad schedule", NOW + 60 * SECOND);
    }

    @Test
    public void test_withoutExtension_changesOnlyButton() {
        Display button = display(NOW).withoutExtension();
        assertEquals(Kind.OPEN_BUTTON, button.kind());
        assertEquals("Ad ?", button.text());
        assertTrue(button.tooltip().startsWith("The browser extension isn't connected"));
        ad.adStarted(60, NOW);
        assertEquals(display(NOW), display(NOW).withoutExtension());
        assertEquals(NextAd.NOTHING, NextAd.NOTHING.withoutExtension());
    }

    private String textBefore(long remaining) {
        update(schedule(NOW + remaining), null, NOW);
        return display(NOW).text();
    }

    private String details() {
        return display(NOW).tooltip().replace("Ad 9:05 PM (in 5 min), ", "");
    }

    private String tooltip(Integer left, Integer max, Instant nextAt) {
        ad.disconnected();
        update(new AdSchedule(null, schedule(NOW + 5 * MINUTE).ads(), left, max, nextAt), null, NOW);
        return details();
    }

    /**
     * @param text The full text, which is at the start of the tooltip
     */
    private void assertTime(String text, long now) {
        Display display = display(now);
        assertTrue(display.tooltip(), (display.tooltip() + ",").startsWith(text + ","));
        assertEquals(Kind.TIME, display.kind());
    }

    private void assertLabel(String text, String tooltip, long now) {
        assertEquals(new Display(Kind.TIME, text, tooltip), display(now));
    }

    private Display display(long now) {
        return ad.display(now, true, true, true);
    }

    private void update(AdSchedule loaded, AdSchedule update, long now) {
        ad.update(tab(1, true, loaded, update), now);
    }

    static ModViewMessage tab(long page, Boolean access, AdSchedule loaded, AdSchedule update) {
        return new ModViewMessage(ModViewMessage.Type.TAB, "example", page, access, loaded, update,
                null, null, 0, null);
    }

    private static AdSchedule schedule(long at) {
        return update(null, at);
    }

    private static AdSchedule update(String kind, long at) {
        return new AdSchedule(kind, List.of(new AdSchedule.Ad(Instant.ofEpochMilli(at), 120)), null, null, null);
    }

}
