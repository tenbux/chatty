
package chatty.gui.components.userinfo;

import chatty.User;
import chatty.util.api.Follower;
import chatty.util.api.UserInfo;
import java.util.List;
import java.util.function.Consumer;

/**
 *
 * @author tduva
 */
public interface UserInfoRequester {

    Follower getSingleFollower(String stream, String streamId, String user, String userId, boolean refresh);

    UserInfo getCachedUserInfo(String channel, Consumer<UserInfo> result);
    
    void requestFollowerInfo(String stream);

    /**
     * @param result Receives true (live), false (offline) or null (unknown),
     * possibly on another thread
     */
    void getLiveStatus(String userId, boolean refresh, Consumer<Boolean> result);

    /**
     * Reads recent messages of the user from the chat log of their channel.
     *
     * @param result Receives the messages from oldest to newest on the EDT,
     * empty if nothing was found or the log can't be used
     */
    void getLoggedMessages(User user, Consumer<List<User.TextMessage>> result);
}
