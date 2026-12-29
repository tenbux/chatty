package chatty.util.irc;

import chatty.Room;
import chatty.User;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A change of the local user's moderator status triggers requesting moderation
 * events, so chat history must not change it unnoticed.
 */
public class UserTagsUtilTest {

    private static final MsgTags MOD_TAGS = MsgTags.create(
            "badges", "moderator/1", "display-name", "TestUser", "color", "#FF0000");
    private static final MsgTags NO_BADGE_TAGS = MsgTags.create(
            "badges", "", "display-name", "TestUser");

    private static User createUser(boolean isLocalUser) {
        User user = new User("testuser", Room.createRegular("#testchannel"));
        user.setLocalUser(isLocalUser);
        return user;
    }

    @Test
    public void test_updateUserFromHistory_localUserBeforeLiveTags_liveTagsStillReportChange() {
        User user = createUser(true);

        UserTagsUtil.updateUserFromHistory(user, MOD_TAGS);

        assertFalse(user.isModerator());
        assertTrue(UserTagsUtil.updateUserFromTags(user, MOD_TAGS));
        assertTrue(user.isModerator());
    }

    @Test
    public void test_updateUserFromHistory_localUserAfterLiveTags_keepsModerator() {
        User user = createUser(true);
        UserTagsUtil.updateUserFromTags(user, MOD_TAGS);

        UserTagsUtil.updateUserFromHistory(user, NO_BADGE_TAGS);

        assertTrue(user.isModerator());
    }

    @Test
    public void test_updateUserFromHistory_localUser_updatesBadges() {
        User user = createUser(true);

        UserTagsUtil.updateUserFromHistory(user, MOD_TAGS);

        assertEquals(IrcBadges.parse("moderator/1"), user.getTwitchBadges());
    }

    @Test
    public void test_updateUserFromHistory_otherUser_updatesModerator() {
        User user = createUser(false);

        UserTagsUtil.updateUserFromHistory(user, MOD_TAGS);

        assertTrue(user.isModerator());
    }

}
