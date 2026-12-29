
package chatty;

import chatty.gui.components.textpane.UserNotice;
import chatty.util.irc.MsgTags;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;

public class HelperPointsMergeTest {

    private static final int WAIT = 50;
    private static final Room ROOM = Room.createRegular("#channel");

    private final List<UserNotice> output = new ArrayList<>();

    @Test
    public void test_pointsMerge_feedFirst_mergesOnce() throws Exception {
        merge(feed("viewer", "w1", "info", "feed text"), chat("viewer", "w1", "chat text"));

        assertEquals(List.of("info|chat text"), results());
    }

    @Test
    public void test_pointsMerge_chatFirst_mergesOnce() throws Exception {
        merge(chat("viewer", "w1", "chat text"), feed("viewer", "w1", "info", "feed text"));

        assertEquals(List.of("info|chat text"), results());
    }

    @Test
    public void test_pointsMerge_differentUsersSameReward_keepsOwnMessages() throws Exception {
        merge(feed("one", "w1", "info one", ""), feed("two", "w1", "info two", ""),
                chat("two", "w1", "text two"), chat("one", "w1", "text one"));

        assertEquals(List.of("info two|text two", "info one|text one"), results());
    }

    @Test
    public void test_pointsMerge_sameUserTwice_printsBoth() throws Exception {
        merge(feed("viewer", "w1", "info 1", ""), feed("viewer", "w1", "info 2", ""),
                chat("viewer", "w1", "text 1"), chat("viewer", "w1", "text 2"));

        assertEquals(List.of("info 1|text 1", "info 2|text 2"), results());
    }

    @Test
    public void test_pointsMerge_sameSource_notMerged() throws Exception {
        merge(chat("viewer", "w1", "text 1"), chat("viewer", "w1", "text 2"));

        assertEquals(List.of("unknown|text 1", "unknown|text 2"), results());
    }

    @Test
    public void test_pointsMerge_differentChannels_notMerged() throws Exception {
        User elsewhere = new User("viewer", Room.createRegular("#other"));
        merge(feed("viewer", "w1", "info", ""),
                new UserNotice("Points", elsewhere, "unknown", "text", MsgTags.create("custom-reward-id", "w1")));

        assertEquals(List.of("info|", "unknown|text"), results());
    }

    @Test
    public void test_pointsMerge_noCounterpart_printsAfterWait() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            Helper.pointsMerge(feed("viewer", "w1", "info", "feed text"), WAIT, output::add);
            assertEquals(0, output.size());
        });

        assertEquals(List.of("info|feed text"), results());
    }

    private void merge(UserNotice... notices) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (UserNotice notice : notices) {
                Helper.pointsMerge(notice, WAIT, output::add);
            }
        });
    }

    /**
     * Waits long enough for notices that weren't merged to be output as well.
     */
    private List<String> results() throws Exception {
        Thread.sleep(WAIT * 6);
        List<String> result = new ArrayList<>();
        SwingUtilities.invokeAndWait(() -> result.addAll(output.stream()
                .map(n -> n.infoText + "|" + n.attachedMessage)
                .collect(Collectors.toList())));
        return result;
    }

    private static UserNotice feed(String user, String reward, String info, String text) {
        return new UserNotice("Points", new User(user, ROOM), info, text,
                MsgTags.create("chatty-source", "eventsub", "custom-reward-id", reward));
    }

    private static UserNotice chat(String user, String reward, String text) {
        return new UserNotice("Points", new User(user, ROOM), "unknown", text,
                MsgTags.create("custom-reward-id", reward));
    }

}
