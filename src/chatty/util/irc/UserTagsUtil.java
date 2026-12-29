
package chatty.util.irc;

import chatty.Helper;
import chatty.User;
import chatty.util.StringUtil;

/**
 *
 * @author tduva
 */
public class UserTagsUtil {

    public static boolean updateUserFromTags(User user, MsgTags tags) {
        if (tags.isEmpty()) {
            return false;
        }
        /**
         * Any and all tag values may be null, so account for that when checking
         * against them.
         */
        // Whether anything in the user changed to warrant an update
        boolean changed = false;

        IrcBadges badges = IrcBadges.parse(tags.get("badges"));
        if (user.setTwitchBadges(badges)) {
            changed = true;
        }

        updateUserBadgeInfo(user, tags, false);
        
        if (user.setDisplayNick(StringUtil.trim(tags.get("display-name")))) {
            changed = true;
        }

        // Update color
        String color = tags.get("color");
        if (color != null && !color.isEmpty()) {
            user.setColor(color);
        }

        // Update user status
        boolean turbo = tags.isTrue("turbo") || badges.hasId("turbo") || badges.hasId("premium");
        if (user.setTurbo(turbo)) {
            changed = true;
        }
        boolean subscriber = badges.hasId("subscriber") || badges.hasId("founder");
        if (user.setSubscriber(subscriber)) {
            changed = true;
        }
        if (user.setVip(badges.hasId("vip"))) {
            changed = true;
        }
        if (user.setModerator(badges.hasId("moderator") || badges.hasId("lead_moderator"))) {
            changed = true;
        }
        if (user.setAdmin(badges.hasId("admin"))) {
            changed = true;
        }
        if (user.setStaff(badges.hasId("staff"))) {
            changed = true;
        }
        
        user.setId(tags.get("user-id"));
        return changed;
    }
    
    /**
     * Update the user from the tags of a message that was not received live. The
     * moderator status of the local user is left unchanged.
     *
     * @param user The user to update
     * @param tags The tags of the message
     */
    public static void updateUserFromHistory(User user, MsgTags tags) {
        if (!user.isLocalUser()) {
            updateUserFromTags(user, tags);
            return;
        }
        // Moderation events are requested when live tags change the moderator
        // status, so if history already set it they would never be requested.
        // Locked so that live tags can't change it before it's restored.
        synchronized (user) {
            boolean isModerator = user.isModerator();
            updateUserFromTags(user, tags);
            user.setModerator(isModerator);
        }
    }
    
    public static void updateUserBadgeInfo(User user, MsgTags tags, boolean source) {
        IrcBadges badgeInfo = IrcBadges.parse(tags.get(source ? "source-badge-info" : "badge-info"));
        String subMonths = badgeInfo.get("subscriber");
        if (subMonths == null) {
            subMonths = badgeInfo.get("founder");
        }
        if (subMonths != null) {
            user.setSubMonths(Helper.parseShort(subMonths, (short) 0));
        }
    }
    
}
