package chatty.gui.components.userinfo;

import chatty.User;
import java.util.List;

/**
 * The messages from the chat log for the user shown in a dialog. Only use in
 * the EDT.
 */
class LoggedMessages {

    private final UserInfoRequester requester;
    private final Runnable onLoaded;

    private User user;
    private List<User.TextMessage> messages = List.of();
    private int currentRequest;

    /**
     * @param requester reads the log, or null to have no logged messages
     * @param onLoaded called when the messages have changed after loading
     */
    LoggedMessages(UserInfoRequester requester, Runnable onLoaded) {
        this.requester = requester;
        this.onLoaded = onLoaded;
    }

    /**
     * Loads the messages of the user. When it's the same user as before the
     * previous messages stay available until then.
     */
    void load(User user) {
        if (requester == null) {
            return;
        }
        if (user != this.user) {
            this.user = user;
            messages = List.of();
        }
        int request = ++currentRequest;
        requester.getLoggedMessages(user, result -> {
            if (request == currentRequest) {
                messages = result;
                onLoaded.run();
            }
        });
    }

    /**
     * @return the messages loaded so far, from oldest to newest
     */
    List<User.TextMessage> get() {
        return messages;
    }
}
