
package chatty.util.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UnlockedEmotesLoaderTest {

    private static final String EMPTY_PAGE = "{\"data\":[],\"pagination\":{}}";

    private final List<PendingPage> requests = new ArrayList<>();
    private final List<EmoticonUpdate> updates = new ArrayList<>();
    private final UnlockedEmotesLoader loader = new UnlockedEmotesLoader(
            (userId, token, cursor, listener) -> requests.add(new PendingPage(userId, token, cursor, listener)),
            updates::add);

    private record PendingPage(String userId, String token, String cursor, UnlockedEmotesLoader.PageListener listener) {
    }

    private static String emote(String id, String name, String type, String set) {
        return String.format("{\"id\":\"%s\",\"name\":\"%s\",\"emote_type\":\"%s\",\"emote_set_id\":\"%s\",\"owner_id\":\"1\"}",
                id, name, type, set);
    }

    private static String page(String cursor, String... emotes) {
        String pagination = cursor == null ? "{}" : "{\"cursor\":\"" + cursor + "\"}";
        return "{\"data\":[" + String.join(",", emotes) + "],\"pagination\":" + pagination + "}";
    }

    private static Set<String> codes(EmoticonUpdate update) {
        return update.emotesToAdd.stream().map(e -> e.code).collect(Collectors.toSet());
    }

    @Test
    public void test_parse_mixedTypes_keepsOnlyUnlocks() {
        Set<Emoticon> result = EmoticonParsing.parseUnlockedEmotes(page(null,
                emote("1", "Legendary", "", "uuid"),
                emote("2", "Hype", "hypetrain", ""),
                emote("3", "Reward", "rewards", "33"),
                emote("4", "Sub", "subscriptions", "44"),
                emote("5", "Follow", "follower", "55"),
                emote("6", "Bits", "bitstier", "66"),
                emote("7", "Global", "globals", "0"),
                emote("8", "GlobalSet", "", "0"),
                emote("9", "Smiley", "smilies", "99"),
                emote("10", "NewType", "somethingnew", "100")));
        assertEquals(Set.of("Legendary", "Hype", "Reward", "NewType"),
                result.stream().map(e -> e.code).collect(Collectors.toSet()));
    }

    @Test
    public void test_parse_missingEmoteset_isNotGlobal() {
        Set<Emoticon> result = EmoticonParsing.parseUnlockedEmotes(
                "{\"data\":[{\"id\":\"1\",\"name\":\"Hype\",\"emote_type\":\"hypetrain\"}]}");
        assertEquals(Emoticon.SET_UNKNOWN, result.iterator().next().emoteset);
    }

    @Test
    public void test_parse_invalidJson_returnsNull() {
        assertNull(EmoticonParsing.parseUnlockedEmotes(null));
        assertNull(EmoticonParsing.parseUnlockedEmotes("{\"message\":\"error\"}"));
    }

    @Test
    public void test_load_severalPages_deliversOnceWithAll() {
        loader.load("1", "token");
        requests.get(0).listener.result(page("next", emote("1", "A", "", "a")));
        assertTrue("must not deliver before the last page", updates.isEmpty());
        assertEquals("next", requests.get(1).cursor);

        requests.get(1).listener.result(page(null, emote("1", "A", "", "a"), emote("2", "B", "", "b")));

        assertEquals(1, updates.size());
        assertEquals(EmoticonUpdate.Source.HELIX_USER, updates.get(0).source);
        assertEquals(Set.of("A", "B"), codes(updates.get(0)));
        assertEquals(2, updates.get(0).emotesToAdd.size());
    }

    @Test
    public void test_load_failedPage_keepsPreviousAndAllowsRetry() {
        loader.load("1", "token");
        requests.get(0).listener.result(page("next", emote("1", "A", "", "a")));
        requests.get(1).listener.result(null);
        assertTrue(updates.isEmpty());

        loader.load("1", "token");
        assertEquals(3, requests.size());
        assertNull(requests.get(2).cursor);
    }

    @Test
    public void test_load_repeatedCursor_stops() {
        loader.load("1", "token");
        requests.get(0).listener.result(page("same", emote("1", "A", "", "a")));
        requests.get(1).listener.result(page("same", emote("2", "B", "", "b")));
        assertEquals(2, requests.size());
        assertTrue(updates.isEmpty());
    }

    // QueuedApi drops a request equal to one still pending, so restarting would lose both
    @Test
    public void test_load_sameUserWhileLoading_doesNotRestart() {
        loader.load("1", "token");
        loader.load("1", "token");
        assertEquals(1, requests.size());
        requests.get(0).listener.result(page(null, emote("1", "A", "", "a")));
        assertEquals(1, updates.size());
    }

    @Test
    public void test_load_differentUser_clearsAndIgnoresOldResult() {
        loader.load("1", "token");
        requests.get(0).listener.result(page(null, emote("1", "A", "", "a")));
        loader.load("1", "token");
        loader.load("2", "token2");

        assertEquals(2, updates.size());
        assertTrue(updates.get(1).emotesToAdd.isEmpty());

        requests.get(1).listener.result(page(null, emote("1", "A", "", "a")));
        assertEquals("result for the previous user must be ignored", 2, updates.size());

        requests.get(2).listener.result(page(null, emote("2", "B", "", "b")));
        assertEquals(Set.of("B"), codes(updates.get(2)));
    }

    @Test
    public void test_clear_whileLoading_deliversEmptyAndIgnoresResult() {
        loader.load("1", "token");
        loader.clear();
        requests.get(0).listener.result(page(null, emote("1", "A", "", "a")));
        assertEquals(1, updates.size());
        assertTrue(updates.get(0).emotesToAdd.isEmpty());
    }

    @Test
    public void test_load_noUnlocks_deliversEmpty() {
        loader.load("1", "token");
        requests.get(0).listener.result(EMPTY_PAGE);
        assertEquals(1, updates.size());
        assertTrue(updates.get(0).emotesToAdd.isEmpty());
    }

    @Test
    public void test_load_missingLogin_requestsNothing() {
        loader.load("", "token");
        loader.load("1", "");
        assertTrue(requests.isEmpty());
    }

}
