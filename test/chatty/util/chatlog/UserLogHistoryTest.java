package chatty.util.chatlog;

import chatty.User;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class UserLogHistoryTest {

    private static final ZoneId ZONE = ZoneId.of("UTC");
    private static final long T = ms("2026-10-02T12:00:00Z");
    private static final int MAX = 250;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static long ms(String time) {
        return Instant.parse(time).toEpochMilli();
    }

    private List<User.TextMessage> read(String log, int max) throws IOException {
        Files.writeString(folder.getRoot().toPath().resolve("2026-10-02_#testchan.log"), log);
        ChannelLogReader reader = new ChannelLogReader(folder.getRoot().toPath(), "#testchan", "daily", ZONE);
        return UserLogHistory.read(reader, "viewer_one",
                ms("2026-10-02T10:00:00Z"), ms("2026-10-02T13:00:00Z"), ZONE, max);
    }

    /** Seconds are relative to {@link #T}. */
    private static User.TextMessage message(double seconds, String text) {
        return new User.TextMessage(T + Math.round(seconds * 1000), text, false, null, null);
    }

    private static List<String> texts(List<? extends User.Message> messages) {
        List<String> result = new ArrayList<>();
        for (User.Message m : messages) {
            result.add((m.getTime() - T) / 1000.0 + " "
                    + (m instanceof User.TextMessage tm ? tm.text : "other"));
        }
        return result;
    }

    private static List<String> merge(List<User.TextMessage> logged, User.Message... current) {
        return texts(UserLogHistory.merge(logged, Arrays.asList(current), MAX));
    }

    @Test
    public void test_read_severalChatters_returnsOnlyMessagesOfUser() throws IOException {
        List<User.TextMessage> messages = read("""
                # Log started: 2026-10-02 10:00:00 +0000
                [2026-10-02 11:00:00] <%Viewer_One> first
                [2026-10-02 11:00:01] <Viewer_Two> not this
                [2026-10-02 11:00:02] <Viewer_One>* waves
                [2026-10-02 11:00:03] BAN: viewer_one (10s)
                """, MAX);
        assertEquals(2, messages.size());
        assertEquals("first", messages.get(0).text);
        assertEquals(ms("2026-10-02T11:00:00Z"), messages.get(0).getTime());
        assertEquals("waves", messages.get(1).text);
        assertEquals(List.of(false, true), List.of(messages.get(0).action, messages.get(1).action));
    }

    @Test
    public void test_read_outsideOfTimeRange_isLeftOut() throws IOException {
        List<User.TextMessage> messages = read("""
                [2026-10-02 09:59:59] <Viewer_One> too old
                [2026-10-02 10:00:00] <Viewer_One> in range
                [2026-10-02 13:00:01] <Viewer_One> too new
                """, MAX);
        assertEquals(1, messages.size());
        assertEquals("in range", messages.get(0).text);
    }

    @Test
    public void test_read_moreThanMaximum_keepsNewest() throws IOException {
        List<User.TextMessage> messages = read("""
                [2026-10-02 11:00:00] <Viewer_One> a
                [2026-10-02 11:00:01] <Viewer_One> b
                [2026-10-02 11:00:02] <Viewer_One> c
                """, 2);
        assertEquals(2, messages.size());
        assertEquals("b", messages.get(0).text);
        assertEquals("c", messages.get(1).text);
    }

    @Test
    public void test_merge_nothingCurrent_returnsAllLogged() {
        assertEquals(List.of("-60.0 a", "-30.0 b"),
                merge(List.of(message(-60, "a"), message(-30, "b"))));
    }

    @Test
    public void test_merge_restartWithChatHistory_showsOverlapOnce() {
        // The log only has whole seconds, so its time can be before the current message
        assertEquals(List.of("-60.0 old", "0.4 a", "10.6 b"),
                merge(List.of(message(-60, "old"), message(0, "a"), message(10, "b")),
                        message(0.4, "a"), message(10.6, "b")));
    }

    @Test
    public void test_merge_repeatedText_keepsEarlierRepeats() {
        assertEquals(List.of("-3.0 lol", "-1.0 lol", "0.4 lol", "2.4 lol"),
                merge(List.of(message(-3, "lol"), message(-1, "lol"), message(0, "lol"), message(2, "lol")),
                        message(0.4, "lol"), message(2.4, "lol")));
    }

    @Test
    public void test_merge_sameTextLongBefore_isKept() {
        assertEquals(List.of("-60.0 hi", "0.0 hi"),
                merge(List.of(message(-60, "hi")), message(0, "hi")));
    }

    @Test
    public void test_merge_actionWithSameText_isNotTheSameMessage() {
        User.TextMessage action = new User.TextMessage(T - 1000, "hi", true, null, null);
        assertEquals(List.of("-1.0 hi", "0.0 hi"), merge(List.of(action), message(0, "hi")));
    }

    @Test
    public void test_merge_loggedAfterOldestCurrent_isLeftOut() {
        assertEquals(List.of("0.0 a", "20.0 c"),
                merge(List.of(message(10, "b")), message(0, "a"), message(20, "c")));
    }

    @Test
    public void test_merge_currentBanBetweenLogged_isInTimeOrder() {
        User.Message ban = new User.Message(T - 20_000) { };
        assertEquals(List.of("-30.0 a", "-20.0 other", "-10.0 b", "0.0 c"),
                merge(List.of(message(-30, "a"), message(-10, "b")), ban, message(0, "c")));
    }

    @Test
    public void test_merge_moreThanMaximum_dropsOldestLogged() {
        List<User.Message> merged = UserLogHistory.merge(
                List.of(message(-30, "a"), message(-20, "b"), message(-10, "c")),
                List.of(message(0, "d")), 3);
        assertEquals(List.of("-20.0 b", "-10.0 c", "0.0 d"), texts(merged));
    }

    @Test
    public void test_merge_currentAtMaximum_addsNothing() {
        List<User.Message> merged = UserLogHistory.merge(
                List.of(message(-30, "a")), List.of(message(0, "d")), 1);
        assertEquals(List.of("0.0 d"), texts(merged));
        assertTrue(UserLogHistory.merge(List.of(message(-30, "a")), List.of(), 0).isEmpty());
    }
}
