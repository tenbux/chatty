package chatty.gui.components.activity;

import chatty.Room;
import chatty.User;
import chatty.gui.components.activity.ActivityEntry.Kind;
import chatty.gui.components.activity.ActivityEntry.Part;
import chatty.gui.components.textpane.ChatTarget;
import chatty.gui.components.textpane.ModLogInfo;
import chatty.gui.components.textpane.UserNotice;
import chatty.util.api.eventsub.payloads.ModActionPayload;
import chatty.util.api.eventsub.payloads.SuspiciousMessagePayload;
import chatty.util.irc.MsgTags;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ActivityEntriesTest {

    private static final long NOW = 5000;
    private static final long LINE_ID = 77;
    private static final Room ROOM = Room.createRegular("#somestream");
    private static final User USER_A = new User("usera", "UserA", ROOM);

    //==========================
    // Notices
    //==========================

    @Test
    public void test_fromNotice_points() {
        ActivityEntry entry = fromNotice("Points", "UserA redeemed Hydrate (500)", "drink up");

        assertEntry(entry, Kind.REDEEM, "UserA redeemed Hydrate (500): drink up", "usera");
        assertEquals(NOW, entry.time());
        assertNull(entry.key());
        assertFalse(entry.isOwn());
    }

    @Test
    public void test_fromNotice_pointsWithoutMessage() {
        assertEntry(fromNotice("Points", "UserA redeemed Hydrate (500)", null),
                Kind.REDEEM, "UserA redeemed Hydrate (500)", "usera");
    }

    @Test
    public void test_fromNotice_announcement_isNotListed() {
        assertNull(fromNotice("Announcement", "Announcement", "hello"));
    }

    @Test
    public void test_fromNotice_giftSubs() {
        assertNoticeKind(Kind.GIFT_SUB, "subgift", "anonsubgift");
        assertNoticeKind(Kind.GIFT_SUB_TOTAL, "submysterygift", "anonsubmysterygift");
    }

    @Test
    public void test_fromNotice_subs() {
        assertNoticeKind(Kind.SUB, "sub", "resub", "extendsub", "giftpaidupgrade", "anongiftpaidupgrade",
                "primepaidupgrade", "standardpayforward", "communitypayforward");
    }

    @Test
    public void test_fromNotice_incomingRaid() {
        assertNoticeKind(Kind.INCOMING_RAID, "raid");
    }

    @Test
    public void test_fromNotice_watchStreak() {
        assertEquals(Kind.WATCH_STREAK, getNoticeKind(
                MsgTags.create("msg-id", "viewermilestone", "msg-param-category", "watch-streak")));
    }

    @Test
    public void test_fromNotice_otherMilestone_isOtherNotice() {
        assertEquals(Kind.NOTICE, getNoticeKind(
                MsgTags.create("msg-id", "viewermilestone", "msg-param-category", "something-new")));
    }

    @Test
    public void test_fromNotice_otherAndUnknownTypes_areOtherNotices() {
        assertNoticeKind(Kind.NOTICE, "bitsbadgetier", "modiversary", "charity", "something-new");
        assertEquals(Kind.NOTICE, getNoticeKind(MsgTags.EMPTY));
    }

    @Test
    public void test_fromNotice_sharedChatFromHistory_usesSourceType() {
        // Notices recovered after an outage still have the shared chat type
        assertEquals(Kind.GIFT_SUB, getNoticeKind(
                MsgTags.create("msg-id", "sharedchatnotice", "source-msg-id", "subgift")));
    }

    @Test
    public void test_fromNotice_pointsWithNoticeType_isRedeem() {
        ActivityEntry entry = ActivityEntries.fromNotice(new UserNotice("Points", USER_A,
                "UserA redeemed Hydrate", null, MsgTags.create("msg-id", "sub")), NOW);

        assertEquals(Kind.REDEEM, entry.kind());
    }

    private static void assertNoticeKind(Kind expected, String... msgIds) {
        for (String msgId : msgIds) {
            assertEquals(msgId, expected, getNoticeKind(MsgTags.create("msg-id", msgId)));
        }
    }

    private static Kind getNoticeKind(MsgTags tags) {
        return ActivityEntries.fromNotice(
                new UserNotice("Usernotice", USER_A, "UserA did something", null, tags), NOW).kind();
    }

    @Test
    public void test_fromNotice_nameMissing_isPrefixed() {
        assertEntry(fromNotice("Usernotice", "Something happened", null),
                Kind.NOTICE, "UserA: Something happened", "usera");
    }

    @Test
    public void test_fromNotice_historicTag_usesOriginalTime() {
        ActivityEntry entry = ActivityEntries.fromNotice(new UserNotice("Raid", USER_A, "UserA is raiding", null,
                MsgTags.create("historic-timestamp", "1234")), NOW);

        assertEquals(1234, entry.time());
    }

    @Test
    public void test_fromNotice_localizedDisplayName_opensLoginName() {
        User user = new User("userb", "\u30e6\u30fc\u30b6\u30fc", ROOM);
        ActivityEntry entry = ActivityEntries.fromNotice(new UserNotice("Notification", user,
                "\u30e6\u30fc\u30b6\u30fc subscribed", null, MsgTags.EMPTY), NOW);

        assertEntry(entry, Kind.NOTICE, "\u30e6\u30fc\u30b6\u30fc subscribed", "userb");
        assertEquals("\u30e6\u30fc\u30b6\u30fc", entry.parts().get(0).text());
    }

    @Test
    public void test_fromNotice_nameInsideLongerWord_isNotClickable() {
        ActivityEntry entry = ActivityEntries.fromNotice(new UserNotice("Usernotice", new User("ann", ROOM),
                "annual gift by ann today", null, MsgTags.EMPTY), NOW);

        assertEquals(List.of(new Part("annual gift by ", null), new Part("ann", "ann"), new Part(" today", null)),
                entry.parts());
    }

    @Test
    public void test_fromNotice_sharedChat_namesPartnerChannel() {
        MsgTags tags = MsgTags.create("room-id", "1", "source-room-id", "2",
                MsgTags.SHARED_MESSAGE_SOURCE_CHANNEL, "#partner");
        ActivityEntry entry = ActivityEntries.fromNotice(
                new UserNotice("Raid", USER_A, "UserA is raiding", null, tags), NOW);

        assertEquals("UserA is raiding (#partner)", entry.text());
    }

    @Test
    public void test_fromNotice_longMessage_isCut() {
        ActivityEntry entry = fromNotice("Points", "UserA redeemed Hydrate (500)", "x".repeat(400));

        assertEquals("UserA redeemed Hydrate (500): " + "x".repeat(298) + "..", entry.text());
    }

    //==========================
    // Cheers, raids, suspicious
    //==========================

    @Test
    public void test_cheer() {
        ActivityEntry entry = ActivityEntries.cheer(USER_A, 100, "Cheer100 nice", MsgTags.EMPTY, NOW, LINE_ID);

        assertEntry(entry, Kind.CHEER, "UserA cheered 100: Cheer100 nice", "usera");
        assertEquals(NOW, entry.time());
    }

    @Test
    public void test_outgoingRaid() {
        ActivityEntry entry = ActivityEntries.outgoingRaid("userb", 50, NOW, LINE_ID);

        assertEntry(entry, Kind.OUTGOING_RAID, "Now raiding userb with 50 viewers");
        assertEquals(NOW, entry.time());
    }

    @Test
    public void test_adStarted() {
        ChatTarget line = new ChatTarget.Line(LINE_ID);
        ActivityEntry entry = ActivityEntries.adStarted("Ad break started (120s)", NOW, line);

        assertEntry(entry, Kind.AD, "Ad break started (120s)");
        assertEquals(NOW, entry.time());
        assertEquals(line, entry.target());
    }

    @Test
    public void test_adStarted_withoutChatLine_hasNoTarget() {
        assertNull(ActivityEntries.adStarted("Ad break started", NOW, null).target());
    }

    @Test
    public void test_suspicious() {
        SuspiciousMessagePayload data = new SuspiciousMessagePayload("somestream", "usera", "id", null,
                Set.of(SuspiciousMessagePayload.Type.MANUALLY_ADDED),
                SuspiciousMessagePayload.BanEvasionEvaluation.UNKNOWN_EVADER,
                SuspiciousMessagePayload.Treatment.RESTRICTED, Set.of(), "hello");
        ActivityEntry entry = ActivityEntries.suspicious(USER_A, data, NOW);

        assertEntry(entry, Kind.SUSPICIOUS, "UserA: " + data.makeInfo(), "usera");
        assertTrue(entry.text().contains("Restricted"));
        assertEquals("usera", entry.key());
    }

    //==========================
    // Mod actions
    //==========================

    @Test
    public void test_fromModAction_ban() throws ParseException {
        ModActionPayload data = ModActionPayload.decode(modAction("ban", "", "userc", "\"reason\":\"spam by userc\""));
        ActivityEntry entry = ActivityEntries.fromModAction(data, false, LINE_ID);

        assertEntry(entry, Kind.MOD_ACTION, "modb: ban userc spam by userc", "modb", "userc");
        assertEquals(data.action.eventCreatedAt, entry.time());
        assertNull(entry.key());
        assertFalse(entry.isOwn());
        assertTrue(ActivityEntries.fromModAction(data, true, LINE_ID).isOwn());
    }

    @Test
    public void test_fromModAction_targetNamedLikeAction_onlyTargetIsClickable() throws ParseException {
        ActivityEntry entry = ActivityEntries.fromModAction(
                ModActionPayload.decode(modAction("unban", "", "unban", "\"x\":1")), false, LINE_ID);

        assertEntry(entry, Kind.MOD_ACTION, "modb: unban unban", "modb", "unban");
        assertEquals(new Part("unban", "unban"), entry.parts().get(entry.parts().size() - 1));
    }

    @Test
    public void test_fromModAction_sharedChat_namesPartnerChannel() throws ParseException {
        ActivityEntry entry = ActivityEntries.fromModAction(ModActionPayload.decode(modAction("ban",
                "\"source_broadcaster_user_login\":\"partner\",", "userc", "\"reason\":\"\"")), false, LINE_ID);

        assertEquals("modb: ban userc (#partner)", entry.text());
    }

    @Test
    public void test_fromModAction_shoutout_targetIsClickable() {
        assertEntry(ActivityEntries.fromModAction(new ModActionPayload("shoutout", "modb",
                        new ModActionPayload.Shoutout("userc"), "somestream", null), false, LINE_ID),
                Kind.MOD_ACTION, "modb: shoutout userc", "modb", "userc");
    }

    @Test
    public void test_fromModAction_suspiciousUpdate_targetIsClickable() {
        assertEntry(ActivityEntries.fromModAction(new ModActionPayload("restricted", "modb",
                        new ModActionPayload.SuspiciousUpdate("restricted", "userc"), "somestream", null), false, LINE_ID),
                Kind.MOD_ACTION, "modb: suspicious_user_restricted userc", "modb", "userc");
    }

    @Test
    public void test_fromModAction_shieldModeWithoutActionData_isListed() {
        long before = System.currentTimeMillis();
        ActivityEntry entry = ActivityEntries.fromModAction(
                new ModActionPayload("shieldMode", "modb", null, "somestream", null), false, LINE_ID);

        assertEntry(entry, Kind.MOD_ACTION, "modb: shieldMode", "modb");
        assertTrue(entry.time() >= before);
    }

    @Test
    public void test_fromModAction_withoutModerator_hasNoPrefix() {
        for (String moderator : new String[]{null, ""}) {
            assertEntry(ActivityEntries.fromModAction(
                            new ModActionPayload("shieldMode", moderator, null, "somestream", null), false, LINE_ID),
                    Kind.MOD_ACTION, "shieldMode");
        }
    }

    @Test
    public void test_fromModAction_acknowledgedWarning() {
        assertEntry(ActivityEntries.fromModAction(
                        new ModActionPayload("acknowledge_warning", "userc", null, "somestream", null), false, LINE_ID),
                Kind.MOD_ACTION, "userc acknowledged a warning", "userc");
    }

    //==========================
    // AutoMod
    //==========================

    @Test
    public void test_fromModAction_autoModHeld() throws ParseException {
        ActivityEntry entry = ActivityEntries.fromModAction(ModActionPayload.decodeAutomodHeld(autoMod("")), false, LINE_ID);

        assertEntry(entry, Kind.AUTOMOD, "AutoMod held usere: \"bad words\"", "usere");
        assertEquals("msg-1", entry.key());
        assertFalse(entry.isUpdate());
    }

    @Test
    public void test_fromModAction_autoModOutcome() throws ParseException {
        for (String status : List.of("approved", "denied")) {
            ActivityEntry entry = ActivityEntries.fromModAction(ModActionPayload.decodeAutomodUpdate(
                    autoMod(",\"moderator_user_login\":\"modb\",\"status\":\"" + status + "\"")), true, LINE_ID);

            assertEntry(entry, Kind.AUTOMOD, "AutoMod held usere: \"bad words\" (" + status + " by modb)",
                    "usere", "modb");
            assertEquals("msg-1", entry.key());
            assertTrue(entry.isUpdate());
            assertTrue(entry.isOwn());
        }
    }

    @Test
    public void test_fromModAction_autoModExpired() throws ParseException {
        for (String moderator : List.of("null", "\"\"")) {
            ActivityEntry entry = ActivityEntries.fromModAction(ModActionPayload.decodeAutomodUpdate(
                    autoMod(",\"moderator_user_login\":" + moderator + ",\"status\":\"expired\"")), false, LINE_ID);

            assertEntry(entry, Kind.AUTOMOD, "AutoMod held usere: \"bad words\" (expired)", "usere");
            assertTrue(entry.isUpdate());
        }
    }

    @Test
    public void test_fromModAction_autoModOutcomeWithoutModerator() throws ParseException {
        ModActionPayload.ModAction action = ModActionPayload.decodeAutomodHeld(autoMod("")).action;
        ActivityEntry entry = ActivityEntries.fromModAction(
                new ModActionPayload("denied_automod_message", null, action, "somestream", null), false, LINE_ID);

        assertEntry(entry, Kind.AUTOMOD, "AutoMod held usere: \"bad words\" (denied)", "usere");
    }

    @Test
    public void test_fromModAction_autoModUnknownStatus_isNotListed() throws ParseException {
        assertNull(ActivityEntries.fromModAction(
                ModActionPayload.decodeAutomodUpdate(autoMod(",\"status\":\"something\"")), false, LINE_ID));
    }

    //==========================
    // Line in chat
    //==========================

    @Test
    public void test_target_noticeCheerAndRaid_areTheirOwnLine() {
        UserNotice notice = new UserNotice("Points", USER_A, "redeemed Something", null, MsgTags.EMPTY);

        assertEquals(new ChatTarget.Line(notice.lineId), ActivityEntries.fromNotice(notice, NOW).target());
        assertEquals(new ChatTarget.Line(LINE_ID),
                ActivityEntries.cheer(USER_A, 1, "", MsgTags.EMPTY, NOW, LINE_ID).target());
        assertEquals(new ChatTarget.Line(LINE_ID),
                ActivityEntries.outgoingRaid("userb", 50, NOW, LINE_ID).target());
    }

    @Test
    public void test_target_suspicious_isTheMessage() {
        SuspiciousMessagePayload data = new SuspiciousMessagePayload("somestream", "usera", "id", null,
                Set.of(), SuspiciousMessagePayload.BanEvasionEvaluation.UNKNOWN_EVADER,
                SuspiciousMessagePayload.Treatment.RESTRICTED, Set.of(), "hello");

        assertEquals(new ChatTarget.Message(data.aboutMessageId),
                ActivityEntries.suspicious(USER_A, data, NOW).target());
        assertNotNull(data.aboutMessageId);
    }

    @Test
    public void test_target_delete_isTheMessage() throws ParseException {
        ModActionPayload data = ModActionPayload.decode(modAction("delete", "", "userc",
                "\"message_id\":\"msg-2\",\"message_body\":\"text\""));

        assertEquals(new ChatTarget.Message("msg-2"), ActivityEntries.fromModAction(data, false, LINE_ID).target());
    }

    @Test
    public void test_target_banAndTimeout_areTheBanOfTheUser() throws ParseException {
        for (JSONObject json : List.of(
                modAction("ban", "", "userc", "\"reason\":\"\""),
                modAction("timeout", "", "userc", "\"reason\":\"\",\"expires_at\":\"2026-01-01T00:00:00Z\""))) {
            ModActionPayload data = ModActionPayload.decode(json);

            assertEquals(new ChatTarget.Ban(LINE_ID, "userc", data.action.eventCreatedAt),
                    ActivityEntries.fromModAction(data, false, LINE_ID).target());
        }
    }

    @Test
    public void test_target_otherModAction_isTheLineForTheCommand() throws ParseException {
        ModActionPayload data = ModActionPayload.decode(modAction("unban", "", "userc", "\"x\":1"));

        assertEquals(new ChatTarget.ModAction(LINE_ID, ModLogInfo.makeCommand(data), data.action.eventCreatedAt),
                ActivityEntries.fromModAction(data, false, LINE_ID).target());
    }

    @Test
    public void test_target_autoMod_isTheHeldMessage() throws ParseException {
        assertEquals(new ChatTarget.HeldMessage("msg-1"), ActivityEntries.fromModAction(
                ModActionPayload.decodeAutomodHeld(autoMod("")), false, LINE_ID).target());
    }

    //==========================
    // Helper
    //==========================

    private static ActivityEntry fromNotice(String type, String infoText, String message) {
        return ActivityEntries.fromNotice(new UserNotice(type, USER_A, infoText, message, MsgTags.EMPTY), NOW);
    }

    private static void assertEntry(ActivityEntry entry, Kind kind, String text, String... clickable) {
        assertEquals(kind, entry.kind());
        assertEquals(text, entry.text());
        assertEquals(List.of(clickable), entry.parts().stream()
                .map(Part::username).filter(Objects::nonNull).collect(Collectors.toList()));
    }

    private static JSONObject modAction(String action, String eventFields, String target, String actionFields)
            throws ParseException {
        return parse("{\"event\":{\"broadcaster_user_login\":\"somestream\",\"moderator_user_login\":\"modb\","
                + eventFields + "\"action\":\"" + action + "\",\"" + action + "\":{\"user_login\":\"" + target + "\","
                + actionFields + "}}}");
    }

    private static JSONObject autoMod(String extraFields) throws ParseException {
        return parse("{\"event\":{\"broadcaster_user_login\":\"somestream\",\"user_login\":\"usere\","
                + "\"message_id\":\"msg-1\",\"message\":{\"text\":\"bad words\"},\"reason\":\"automod\","
                + "\"automod\":null,\"blocked_term\":null" + extraFields + "}}");
    }

    private static JSONObject parse(String json) throws ParseException {
        return (JSONObject) new JSONParser().parse(json);
    }

}
