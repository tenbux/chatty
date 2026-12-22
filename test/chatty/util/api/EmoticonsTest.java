
package chatty.util.api;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.Assert;
import org.junit.Test;

/**
 *
 * @author tduva
 */
public class EmoticonsTest {
    
    /**
     * Test of parseEmotesTag method, of class Emoticons.
     */
    @Test
    public void testParseEmotesTag() {
        System.out.println("parseEmotesTag (Errors)");
        System.out.println(Emoticons.parseEmotesTag(null));
        System.out.println(Emoticons.parseEmotesTag(""));
        System.out.println(Emoticons.parseEmotesTag("/"));
        System.out.println(Emoticons.parseEmotesTag(""));
        System.out.println(Emoticons.parseEmotesTag("1/2"));
        System.out.println(Emoticons.parseEmotesTag("1:1-2,3-/2:1"));
        
        System.out.println("parseEmotesTag (Regular)");
        System.out.println(Emoticons.parseEmotesTag("1:2-4/2:6-7"));
        System.out.println(Emoticons.parseEmotesTag("4:2-7,10-12/13:2-3"));
    }
    
    @Test
    public void testParseEmotesets() {
        testParseEmotesets2("1,2,3", "1", "2", "3");
        testParseEmotesets2("1,2,", "1", "2");
        testParseEmotesets2("1234_B,0", "1234_B", "0");
        testParseEmotesets2(",,a,,", "a");
        Assert.assertNull(Emoticons.parseEmotesets(",,,"));
        Assert.assertNull(Emoticons.parseEmotesets(""));
        Assert.assertNull(Emoticons.parseEmotesets(null));
        Assert.assertNull(Emoticons.parseEmotesets(" "));
    }
    
    private static void testParseEmotesets2(String input, String... result) {
        Set<String> resultSet = new HashSet<>(Arrays.asList(result));
        Assert.assertEquals(Emoticons.parseEmotesets(input), resultSet);
    }

    /**
     * Regression test: updateLocalEmotes() has two blocks (global emotes,
     * then channel-specific/stream emotes) that used to each individually
     * check "!localEmotesets.equals(emotesets)", but the first block
     * reassigned the field before the second block's check ran, making that
     * check always false - so the channel-specific refresh never ran, not
     * even on the very first call.
     */
    @Test
    public void testUpdateLocalEmotes_refreshesChannelSpecificEmotes() {
        Emoticons emoticons = new Emoticons();
        Emoticon channelEmote = new Emoticon.Builder(Emoticon.Type.TWITCH, "test")
                .setEmoteset("123")
                .addStreamRestriction("somechannel")
                .build();
        emoticons.addEmoticons(new HashSet<>(java.util.List.of(channelEmote)));

        emoticons.updateLocalEmotes(new HashSet<>(java.util.List.of("123")));

        Assert.assertTrue("channel-specific emote must become usable once its "
                        + "emoteset is in the local emotesets",
                emoticons.getUsableEmotesByStream("somechannel").contains(channelEmote));
    }

    private static Emoticon twitchEmote(String id, String code, String emoteset) {
        return new Emoticon.Builder(Emoticon.Type.TWITCH, code)
                .setStringId(id)
                .setEmoteset(emoteset)
                .build();
    }

    private static void setUnlocked(Emoticons emoticons, Emoticon... emotes) {
        emoticons.updateEmoticons(new EmoticonUpdate.Builder(new HashSet<>(Arrays.asList(emotes)))
                .setSource(EmoticonUpdate.Source.HELIX_USER)
                .build());
    }

    @Test
    public void test_unlockedEmotes_emotesetsChange_staysUsable() {
        Emoticons emoticons = new Emoticons();
        Emoticon known = twitchEmote("1", "KappaRare", "uuid");
        Emoticon unknown = twitchEmote("2", "HypeEmote", "");
        setUnlocked(emoticons, known, unknown);

        emoticons.updateLocalEmotes(new HashSet<>(Arrays.asList("0", "5")));

        Assert.assertEquals(Set.of(known, unknown), new HashSet<>(emoticons.getUnlockedTwitchEmotes()));
        Assert.assertTrue(emoticons.getUsableGlobalTwitchEmotes().containsAll(Set.of(known, unknown)));
        Assert.assertTrue(emoticons.isUnlocked(unknown));
        Assert.assertFalse("unlocks aren't available to everyone",
                emoticons.getGlobalTwitchEmotes().contains(unknown));
    }

    @Test
    public void test_unlockedEmotes_replaced_removesOldOnes() {
        Emoticons emoticons = new Emoticons();
        Emoticon lost = twitchEmote("1", "Lost", "");
        Emoticon viaEmoteset = twitchEmote("2", "ViaSet", "5");
        emoticons.updateLocalEmotes(new HashSet<>(Arrays.asList("5")));
        setUnlocked(emoticons, lost, viaEmoteset);

        setUnlocked(emoticons);

        Assert.assertTrue(emoticons.getUnlockedTwitchEmotes().isEmpty());
        Assert.assertFalse(emoticons.getUsableGlobalTwitchEmotes().contains(lost));
        Assert.assertTrue("still accessible through its emoteset",
                emoticons.getUsableGlobalTwitchEmotes().contains(viaEmoteset));
    }

    @Test
    public void test_unlockedEmotes_sameIdFromEmoteset_isUsableOnce() {
        for (boolean isUnlockFirst : new boolean[]{true, false}) {
            Emoticons emoticons = new Emoticons();
            emoticons.updateLocalEmotes(new HashSet<>(Arrays.asList("5")));
            Emoticon fromSet = twitchEmote("1", "Dup", "5");
            Emoticon unlocked = twitchEmote("1", "Dup", "");
            if (isUnlockFirst) {
                setUnlocked(emoticons, unlocked);
                emoticons.addEmoticons(new HashSet<>(Arrays.asList(fromSet)));
            }
            else {
                emoticons.addEmoticons(new HashSet<>(Arrays.asList(fromSet)));
                setUnlocked(emoticons, unlocked);
            }
            Assert.assertEquals(Set.of(fromSet), new HashSet<>(emoticons.getUsableGlobalTwitchEmotes()));
            Assert.assertSame("same object as in chat, so animations stay synchronized",
                    fromSet, emoticons.getUnlockedTwitchEmotes().iterator().next());
        }
    }

    @Test
    public void test_unlockedEmotes_seenInChatBefore_keepsEmotesetFromUnlock() {
        Emoticons emoticons = new Emoticons();
        emoticons.addTempEmoticon(twitchEmote("1", "KappaRare", Emoticon.SET_UNKNOWN));

        setUnlocked(emoticons, twitchEmote("1", "KappaRare", "uuid"));

        Assert.assertEquals("uuid", emoticons.getUnlockedTwitchEmotes().iterator().next().emoteset);
    }

}
