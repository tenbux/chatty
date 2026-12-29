
package chatty.gui.components.userinfo;

import chatty.Helper;
import chatty.User;
import chatty.gui.GuiUtil;
import chatty.gui.MainGui;
import chatty.gui.components.menus.ContextMenuListener;
import chatty.util.RecentlyAffectedUsers;
import chatty.util.Timestamp;
import chatty.util.api.Follower;
import chatty.util.api.FollowerInfo;
import chatty.util.api.TwitchApi;
import chatty.util.api.UserInfo;
import chatty.util.chatlog.ChannelLogReader;
import chatty.util.chatlog.UserLogHistory;
import chatty.util.settings.Settings;

import javax.swing.SwingUtilities;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.event.WindowListener;
import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 *
 * @author tduva
 */
public class UserInfoManager {
    
    private static final Logger LOGGER = Logger.getLogger(UserInfoManager.class.getName());
    
    /** How far back messages are read from the chat log. */
    private static final long LOG_HISTORY_TIME = TimeUnit.DAYS.toMillis(7);
    
    private final ExecutorService logExecutor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("UserLogHistory").factory());
    
    private final List<UserInfoDialog> dialogs = new ArrayList<>();
    private final WindowListener closeListener;
    
    private final Window dummyWindow = new Window(null);
    
    private final MainGui main;
    private final Settings settings;
    private final ContextMenuListener contextMenuListener;
    private final UserInfoListener userInfoListener;
    private final UserInfoRequester userInfoRequester;
    
    private String buttonsDef;
    private float fontSize;
    private Timestamp timestampFormat;
    
    public UserInfoManager(final MainGui owner, Settings settings,
            final ContextMenuListener contextMenuListener, TwitchApi api) {
        this.main = owner;
        this.settings = settings;
        this.contextMenuListener = contextMenuListener;
        closeListener = new WindowAdapter() {
            
            @Override
            public void windowClosed(WindowEvent e) {
                handleClosed(e.getWindow());
            }
            
        };
        userInfoListener = (room, command, parameters) -> main.anonCustomCommand(room, command, parameters);
        userInfoRequester = new UserInfoRequester() {

            @Override
            public Follower getSingleFollower(String stream, String streamId, String user, String userId, boolean refresh) {
                return api.getSingleFollower(stream, streamId, user, userId, refresh);
            }

            @Override
            public UserInfo getCachedUserInfo(String channel, Consumer<UserInfo> result) {
                return api.getCachedUserInfo(channel, result);
            }
            
            @Override
            public void requestFollowerInfo(String stream) {
                api.getFollowers(stream, false);
            }

            @Override
            public void getLiveStatus(String userId, boolean refresh, Consumer<Boolean> result) {
                api.getChatterLiveStatus(userId, refresh, result);
            }

            @Override
            public void getLoggedMessages(User user, Consumer<List<User.TextMessage>> result) {
                readLoggedMessages(user, result);
            }

        };
    }
    
    /**
     * Settings are read here in the EDT, only the files are read in the
     * background.
     */
    private void readLoggedMessages(User user, Consumer<List<User.TextMessage>> result) {
        String channelName = user.getRoom().getFilename();
        ZoneId zone = ZoneId.systemDefault();
        ChannelLogReader reader = main.createChannelLogReader(channelName, zone);
        if (reader == null) {
            result.accept(List.of());
            return;
        }
        int maxMessages = user.getMaxNumberOfLines();
        int filterMode = (int) settings.getLong("filterCombiningCharacters");
        long now = System.currentTimeMillis();
        logExecutor.execute(() -> {
            List<User.TextMessage> messages = new ArrayList<>();
            try {
                for (User.TextMessage m : UserLogHistory.read(reader, user.getName(),
                        now - LOG_HISTORY_TIME, now, zone, maxMessages)) {
                    // Messages in the current session are filtered, but not in the log
                    String text = Helper.filterCombiningCharacters(m.text, "****", filterMode);
                    messages.add(new User.TextMessage(m.getTime(), text, m.action, null, null));
                }
            } catch (IOException | RuntimeException ex) {
                LOGGER.log(Level.WARNING, "User info: could not read messages from the log of " + channelName, ex);
            }
            SwingUtilities.invokeLater(() -> result.accept(messages));
        });
    }
    
    public Window getDummyWindow() {
        return dummyWindow;
    }
    
    public void setUserDefinedButtonsDef(String def) {
        this.buttonsDef = def;
        for (UserInfoDialog dialog : dialogs) {
            dialog.setUserDefinedButtonsDef(def, false);
        }
    }
    
    public void update(User user, String localUsername) {
        for (UserInfoDialog dialog : dialogs) {
            dialog.update(user, localUsername);
        }
    }

    public void setFollowInfo(String stream, String user, TwitchApi.RequestResultCode result, Follower follow) {
        for (UserInfoDialog dialog : dialogs) {
            dialog.setFollowInfo(stream, user, follow, result);
        }
    }
    
    public void setFollowerInfo(FollowerInfo info) {
        for (UserInfoDialog dialog : dialogs) {
            dialog.setFollowerInfo(info);
        }
    }
    
    public void setFontSize(float fontSize) {
        this.fontSize = fontSize;
        for (UserInfoDialog dialog : dialogs) {
            dialog.setFontSize(fontSize);
        }
    }
    
    public void show(Component owner, User user, String msgId, String autoModMsgId, String localUsername, boolean keepPosition) {
        UserInfoDialog dialogToShow = getBestByUser(user);
        if (dialogToShow == null) {
            dialogToShow = getFirstUnpinned();
        }
        if (dialogToShow == null) {
            dialogToShow = createNew();
            setInitialLocationAndSize(dialogToShow);
            dialogs.add(dialogToShow);
            main.setWindowAttached(dialogToShow, true);
        }
        if (settings.getBoolean("openUserDialogByMouse") && dialogToShow.isPinned() && !keepPosition) {
            GuiUtil.setLocationToMouse(dialogToShow);
        }
        saveLocationAndSize(dialogToShow);
        dialogToShow.show(owner, user, msgId, autoModMsgId, localUsername);
    }
    
    private UserInfoDialog getFirstUnpinned() {
        for (UserInfoDialog dialog : dialogs) {
            if (dialog.isPinned()) {
                return dialog;
            }
        }
        return null;
    }
    
    private int numUnpinned() {
        int num = 0;
        for (UserInfoDialog dialog : dialogs) {
            if (dialog.isPinned()) {
                num++;
            }
        }
        return num;
    }
    
    private UserInfoDialog getBestByUser(User user) {
        // First try to find existing one for user, if enabled
        if (settings.getBoolean("reuseUserDialog")) {
            for (UserInfoDialog dialog : dialogs) {
                if (dialog.getUser() == user && dialog.isVisible()) {
                    return dialog;
                }
            }
        }
        // Then try to find visible and unpinned one
        for (UserInfoDialog dialog : dialogs) {
            if (dialog.isPinned() && dialog.isVisible()) {
                return dialog;
            }
        }
        return null;
    }
    
    private UserInfoDialog createNew() {
        UserInfoDialog dialog = new UserInfoDialog(main, userInfoListener, userInfoRequester, settings, contextMenuListener);
        dialog.setUserDefinedButtonsDef(buttonsDef, false);
        dialog.setFontSize(fontSize);
        dialog.setTimestampFormat(timestampFormat);
        return dialog;
    }
    
    private void setInitialLocationAndSize(UserInfoDialog dialog) {
        Point targetLocation = dummyWindow.getLocation();
        if (dummyWindow.getWidth() == 0) {
            // Since size (and location) has not been set from the settings,
            // move window according to actual dialog size
            targetLocation.translate(- dialog.getWidth() / 2, - dialog.getHeight() / 2);
        }
        if (isLocationUsed(targetLocation)) {
            targetLocation.translate(20, 20);
        }
        if (dummyWindow.getWidth() > 0) {
            dialog.setSize(dummyWindow.getSize());
        } else {
            // Default size
            dialog.setSize(400, 360);
        }
        dialog.setLocation(targetLocation);
        dialog.addWindowListener(closeListener);
    }
    
    private void handleClosed(Component c) {
        UserInfoDialog dialog = (UserInfoDialog)c;
        if (canRemove(dialog)) {
            dialogs.remove(dialog);
            main.setWindowAttached(dialog, false);
            dialog.cleanUp();
        } else {
            dialog.setPinned(false);
        }
        if (dialog.isPinned() && numUnpinned() == 1) {
            saveLocationAndSize(dialog);
        }
        RecentlyAffectedUsers.addUser(dialog.getUser());
    }
    
    private void saveLocationAndSize(Component c) {
        UserInfoDialog dialog = (UserInfoDialog)c;
        if (dialog.isPinned()) {
            dummyWindow.setSize(dialog.getSize());
            dummyWindow.setLocation(dialog.getLocation());
        }
    }
    
    private boolean canRemove(UserInfoDialog dialog) {
        int numUnpinned = numUnpinned();
        return !dialog.isPinned() || numUnpinned != 1;
    }
    
    private boolean isLocationUsed(Point location) {
        for (UserInfoDialog dialog : dialogs) {
            if (dialog.getLocation().equals(location)) {
                return true;
            }
        }
        return false;
    }
    
    public void aboutToSaveSettings() {
        UserInfoDialog dialog = getFirstUnpinned();
        if (dialog != null) {
            dummyWindow.setLocation(dialog.getLocation());
            dummyWindow.setSize(dialog.getSize());
        }
    }

    public void setTimestampFormat(Timestamp timestampFormat) {
        this.timestampFormat = timestampFormat;
        for (UserInfoDialog dialog : dialogs) {
            dialog.setTimestampFormat(timestampFormat);
        }
    }
    
}
