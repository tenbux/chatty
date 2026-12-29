package chatty.gui.components.userinfo;

import chatty.Room;
import chatty.User;
import chatty.util.api.Follower;
import chatty.util.api.UserInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class LoggedMessagesTest {

    private static final Room ROOM = Room.createRegular("#testchan");

    private final List<Consumer<List<User.TextMessage>>> requests = new ArrayList<>();
    private int numLoaded;
    private final LoggedMessages messages = new LoggedMessages(new UserInfoRequester() {

        @Override
        public Follower getSingleFollower(String stream, String streamId, String user, String userId, boolean refresh) {
            return null;
        }

        @Override
        public UserInfo getCachedUserInfo(String channel, Consumer<UserInfo> result) {
            return null;
        }

        @Override
        public void requestFollowerInfo(String stream) {
        }

        @Override
        public void getLiveStatus(String userId, boolean refresh, Consumer<Boolean> result) {
        }

        @Override
        public void getLoggedMessages(User user, Consumer<List<User.TextMessage>> result) {
            requests.add(result);
        }
    }, () -> numLoaded++);

    private static List<User.TextMessage> logged(String text) {
        return List.of(new User.TextMessage(0, text, false, null, null));
    }

    @Test
    public void test_load_resultArrives_isAvailable() {
        messages.load(new User("viewer_one", ROOM));
        requests.get(0).accept(logged("a"));
        assertEquals("a", messages.get().get(0).text);
        assertEquals(1, numLoaded);
    }

    @Test
    public void test_load_otherUserDuringLoad_dropsLateResult() {
        messages.load(new User("viewer_one", ROOM));
        messages.load(new User("viewer_two", ROOM));
        requests.get(1).accept(logged("two"));
        requests.get(0).accept(logged("one"));
        assertEquals("two", messages.get().get(0).text);
        assertEquals(1, numLoaded);
    }

    @Test
    public void test_load_otherUser_clearsMessagesOfPreviousUser() {
        messages.load(new User("viewer_one", ROOM));
        requests.get(0).accept(logged("one"));
        messages.load(new User("viewer_two", ROOM));
        assertEquals(List.of(), messages.get());
    }

    @Test
    public void test_load_sameUserAgain_keepsMessagesUntilLoaded() {
        User user = new User("viewer_one", ROOM);
        messages.load(user);
        requests.get(0).accept(logged("one"));
        messages.load(user);
        assertEquals("one", messages.get().get(0).text);
        assertEquals(2, requests.size());
    }

    @Test
    public void test_load_withoutRequester_isEmpty() {
        LoggedMessages none = new LoggedMessages(null, () -> { });
        none.load(new User("viewer_one", ROOM));
        assertEquals(List.of(), none.get());
    }
}
