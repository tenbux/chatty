package chatty.gui.components.activity;

import chatty.gui.components.activity.ActivityEntry.Kind;
import chatty.gui.components.activity.ActivityEntry.Part;
import chatty.gui.components.textpane.ChatTarget;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ActivityLogTest {

    private static final Set<Kind> NONE_HIDDEN = EnumSet.noneOf(Kind.class);

    private final ActivityLog log = new ActivityLog();

    @Test
    public void test_add_olderEntry_isSortedByTime() {
        add(notice(10, "a"));
        add(notice(30, "b"));
        add(notice(20, "c"));
        add(notice(20, "d"));

        assertEquals(List.of("a", "c", "d", "b"), texts());
    }

    @Test
    public void test_add_overLimit_dropsOldestByTime() {
        fill(1, 301);

        List<ActivityEntry> entries = log.getEntries(NONE_HIDDEN);
        assertEquals(300, entries.size());
        assertEquals(2, entries.get(0).time());
        assertEquals(301, entries.get(299).time());
    }

    @Test
    public void test_add_olderThanFullList_isDropped() {
        fill(100, 300);
        log.markRead();

        assertFalse(add(notice(1, "late")));

        assertFalse(log.hasUnread(NONE_HIDDEN));
        assertEquals(300, log.getEntries(NONE_HIDDEN).size());
        assertFalse(texts().contains("late"));
    }

    @Test
    public void test_add_ignored_isNotListed() {
        assertFalse(log.add(notice(1, "a"), true, false));

        assertEquals(List.of(), texts());
        assertFalse(log.hasUnread(NONE_HIDDEN));
    }

    @Test
    public void test_add_autoModOutcome_replacesHeldEntry() {
        add(held(10, "id", "held"));
        add(notice(20, "other"));

        assertTrue(add(outcome(30, "id", "held (denied)")));

        assertEquals(List.of("held (denied)", "other"), texts());
        assertEquals(10, log.getEntries(NONE_HIDDEN).get(0).time());
    }

    @Test
    public void test_add_ignoredAutoModOutcome_stillUpdatesHeldEntry() {
        add(held(10, "id", "held"));

        assertTrue(log.add(outcome(30, "id", "held (denied)"), true, false));

        assertEquals(List.of("held (denied)"), texts());
    }

    @Test
    public void test_add_ignoredAutoModOutcomeWithoutHeld_isNotListed() {
        assertFalse(log.add(outcome(30, "id", "held (denied)"), true, false));

        assertEquals(List.of(), texts());
    }

    @Test
    public void test_add_autoModOutcomeWithoutHeld_addsEntry() {
        assertTrue(add(outcome(30, "id", "held (denied)")));

        assertEquals(List.of("held (denied)"), texts());
    }

    @Test
    public void test_add_outcome_keepsTarget() {
        ChatTarget target = new ChatTarget.HeldMessage("id");
        add(new ActivityEntry(10, Kind.AUTOMOD, parts("held"), "id", false, false, target));

        add(new ActivityEntry(30, Kind.AUTOMOD, parts("denied"), "id", false, true, target));

        assertEquals(target, log.getEntries(NONE_HIDDEN).get(0).target());
    }

    @Test
    public void test_add_heldAfterOutcome_keepsOutcome() {
        add(outcome(30, "id", "held (denied)"));

        assertFalse(add(held(31, "id", "held")));

        assertEquals(List.of("held (denied)"), texts());
    }

    @Test
    public void test_add_sameSuspiciousUser_isListedOnce() {
        assertTrue(add(suspicious(1, "usera")));
        assertFalse(add(suspicious(2, "usera")));
        assertTrue(add(suspicious(3, "userb")));
        assertEquals(2, log.getEntries(NONE_HIDDEN).size());

        fill(10, 300);

        assertFalse(add(suspicious(1000, "usera")));
    }

    @Test
    public void test_add_suspiciousUserIgnoredFirst_isListedLater() {
        assertFalse(log.add(suspicious(1, "usera"), true, false));

        assertTrue(add(suspicious(2, "usera")));
    }

    @Test
    public void test_getEntries_hiddenKind_isLeftOut() {
        add(notice(1, "a"));
        add(suspicious(2, "usera"));

        assertEquals(1, log.getEntries(EnumSet.of(Kind.NOTICE)).size());
        assertEquals(Kind.SUSPICIOUS, log.getEntries(EnumSet.of(Kind.NOTICE)).get(0).kind());
        assertEquals(2, log.getEntries(NONE_HIDDEN).size());
    }

    @Test
    public void test_hasUnread() {
        assertFalse(log.hasUnread(NONE_HIDDEN));

        log.add(new ActivityEntry(1, Kind.MOD_ACTION, parts("own"), null, true, false), false, false);
        assertFalse("own action", log.hasUnread(NONE_HIDDEN));

        log.add(notice(2, "a"), false, true);
        assertFalse("panel open", log.hasUnread(NONE_HIDDEN));

        add(held(3, "id", "held"));
        assertTrue("panel closed", log.hasUnread(NONE_HIDDEN));
        assertFalse("hidden kind", log.hasUnread(EnumSet.of(Kind.AUTOMOD)));

        log.markRead();
        assertFalse("after markRead", log.hasUnread(NONE_HIDDEN));

        add(outcome(4, "id", "held (denied)"));
        assertFalse("update of a held entry", log.hasUnread(NONE_HIDDEN));
    }

    @Test
    public void test_clear_forgetsEverything() {
        add(suspicious(1, "usera"));

        log.clear();

        assertEquals(List.of(), texts());
        assertFalse(log.hasUnread(NONE_HIDDEN));
        assertTrue(add(suspicious(2, "usera")));
    }

    private boolean add(ActivityEntry entry) {
        return log.add(entry, false, false);
    }

    private void fill(long firstTime, int count) {
        for (int i = 0; i < count; i++) {
            add(notice(firstTime + i, "n" + i));
        }
    }

    private List<String> texts() {
        return log.getEntries(NONE_HIDDEN).stream().map(ActivityEntry::text).collect(Collectors.toList());
    }

    private static List<Part> parts(String text) {
        return List.of(new Part(text, null));
    }

    private static ActivityEntry notice(long time, String text) {
        return new ActivityEntry(time, Kind.NOTICE, parts(text), null, false, false);
    }

    private static ActivityEntry held(long time, String msgId, String text) {
        return new ActivityEntry(time, Kind.AUTOMOD, parts(text), msgId, false, false);
    }

    private static ActivityEntry outcome(long time, String msgId, String text) {
        return new ActivityEntry(time, Kind.AUTOMOD, parts(text), msgId, false, true);
    }

    private static ActivityEntry suspicious(long time, String username) {
        return new ActivityEntry(time, Kind.SUSPICIOUS, parts(username), username, false, false);
    }

}
