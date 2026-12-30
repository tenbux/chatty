package chatty.gui.components.activity;

import chatty.User;
import chatty.gui.components.activity.ActivityEntry.Kind;
import chatty.gui.components.activity.ActivityEntry.Part;
import chatty.gui.components.textpane.ChatTarget;
import chatty.gui.components.textpane.ModLogInfo;
import chatty.gui.components.textpane.UserNotice;
import chatty.util.StringUtil;
import chatty.util.api.eventsub.payloads.ModActionPayload;
import chatty.util.api.eventsub.payloads.SuspiciousMessagePayload;
import chatty.util.irc.MsgTags;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns channel events into entries for the activity list. All methods return
 * null if the event shouldn't be listed.
 */
public class ActivityEntries {

    private static final int MAX_TEXT_LENGTH = 300;

    /**
     * @param notice The notice
     * @param now The time to use if the notice doesn't have its own
     * @return The entry, or null
     */
    public static ActivityEntry fromNotice(UserNotice notice, long now) {
        if (notice.type.equals("Announcement")) {
            return null;
        }
        Kind kind = notice.type.equals("Points") ? Kind.REDEEM : getNoticeKind(notice.tags);
        List<Part> parts = new ArrayList<>();
        addInfoText(parts, notice.infoText, notice.user);
        addMessage(parts, notice.attachedMessage);
        addSourceChannel(parts, getSourceChannel(notice.tags));
        return new ActivityEntry(getTime(notice.tags, now), kind, parts, null, false, false,
                new ChatTarget.Line(notice.lineId));
    }

    private static Kind getNoticeKind(MsgTags tags) {
        String type = tags.get("msg-id", "");
        if (type.equals("sharedchatnotice")) {
            // Only replaced by the source type for live notices, not for those from history
            type = tags.get("source-msg-id", "");
        }
        return switch (type) {
            case "subgift", "anonsubgift" -> Kind.GIFT_SUB;
            case "submysterygift", "anonsubmysterygift" -> Kind.GIFT_SUB_TOTAL;
            case "sub", "resub", "extendsub", "giftpaidupgrade", "anongiftpaidupgrade", "primepaidupgrade",
                    "standardpayforward", "communitypayforward" -> Kind.SUB;
            case "raid" -> Kind.INCOMING_RAID;
            case "viewermilestone" -> tags.isValue("msg-param-category", "watch-streak")
                    ? Kind.WATCH_STREAK : Kind.NOTICE;
            default -> Kind.NOTICE;
        };
    }

    /**
     * @param data The mod action, or AutoMod hold or outcome
     * @param isOwn Whether the local user performed the action
     * @param lineId The ID of the line in chat for it
     * @return The entry, or null
     */
    public static ActivityEntry fromModAction(ModActionPayload data, boolean isOwn, long lineId) {
        if (data.type == ModActionPayload.Type.UNMODDED) {
            return null;
        }
        if (data.action instanceof ModActionPayload.AutoModMessageUpdate update) {
            return fromAutoMod(data, update, isOwn);
        }
        List<Part> parts = new ArrayList<>();
        if (data.moderation_action.equals("acknowledge_warning")) {
            parts.add(user(data.created_by));
            parts.add(text(" acknowledged a warning"));
        }
        else {
            if (!StringUtil.isNullOrEmpty(data.created_by)) {
                parts.add(user(data.created_by));
                parts.add(text(": "));
            }
            addCommand(parts, shorten(data.getPseudoCommandStringNoSlash()), getTarget(data));
        }
        addSourceChannel(parts, data.getSourceChannel());
        return new ActivityEntry(data.action.eventCreatedAt, Kind.MOD_ACTION, parts, null, isOwn, false,
                getChatTarget(data, lineId));
    }

    private static ChatTarget getChatTarget(ModActionPayload data, long lineId) {
        if (data.action instanceof ModActionPayload.Delete delete) {
            return new ChatTarget.Message(delete.getMsgId());
        }
        long time = data.action.eventCreatedAt;
        if (data.action instanceof ModActionPayload.Ban || data.action instanceof ModActionPayload.Timeout) {
            return new ChatTarget.Ban(lineId, getTarget(data), time);
        }
        return new ChatTarget.ModAction(lineId, ModLogInfo.makeCommand(data), time);
    }

    private static ActivityEntry fromAutoMod(ModActionPayload data, ModActionPayload.AutoModMessageUpdate update,
                                             boolean isOwn) {
        String outcome;
        switch (data.type) {
            case AUTOMOD_FILTERED -> outcome = null;
            case AUTOMOD_APPROVED -> outcome = "approved";
            case AUTOMOD_DENIED -> outcome = "denied";
            case AUTOMOD_EXPIRED -> outcome = "expired";
            default -> {
                return null;
            }
        }
        List<Part> parts = new ArrayList<>();
        parts.add(text("AutoMod held "));
        parts.add(user(update.getUsername()));
        parts.add(text(": \"" + shorten(update.getMessage()) + "\""));
        if (outcome != null) {
            boolean hasModerator = data.type != ModActionPayload.Type.AUTOMOD_EXPIRED
                    && !StringUtil.isNullOrEmpty(data.created_by);
            if (hasModerator) {
                parts.add(text(" (" + outcome + " by "));
                parts.add(user(data.created_by));
                parts.add(text(")"));
            }
            else {
                parts.add(text(" (" + outcome + ")"));
            }
        }
        addSourceChannel(parts, data.getSourceChannel());
        return new ActivityEntry(data.action.eventCreatedAt, Kind.AUTOMOD, parts, update.getMsgId(),
                isOwn, outcome != null, new ChatTarget.HeldMessage(update.getMsgId()));
    }

    public static ActivityEntry cheer(User user, int bits, String message, MsgTags tags, long now, long lineId) {
        List<Part> parts = new ArrayList<>();
        parts.add(user(user));
        parts.add(text(" cheered " + bits));
        addMessage(parts, message);
        addSourceChannel(parts, getSourceChannel(tags));
        return new ActivityEntry(getTime(tags, now), Kind.CHEER, parts, null, false, false,
                new ChatTarget.Line(lineId));
    }

    public static ActivityEntry outgoingRaid(String toLogin, int viewers, long now, long lineId) {
        List<Part> parts = List.of(text(String.format("Now raiding %s with %d viewers", toLogin, viewers)));
        return new ActivityEntry(now, Kind.OUTGOING_RAID, parts, null, false, false,
                new ChatTarget.Line(lineId));
    }

    /**
     * @param text The text to show
     * @param now The current time in milliseconds
     * @param target The line in chat, or null if it isn't shown in chat
     * @return The entry
     */
    public static ActivityEntry adStarted(String text, long now, ChatTarget target) {
        return new ActivityEntry(now, Kind.AD, List.of(text(text)), null, false, false, target);
    }

    public static ActivityEntry suspicious(User user, SuspiciousMessagePayload data, long now) {
        List<Part> parts = List.of(user(user), text(": " + data.makeInfo()));
        return new ActivityEntry(now, Kind.SUSPICIOUS, parts, user.getName(), false, false,
                new ChatTarget.Message(data.aboutMessageId));
    }

    //==========================
    // Building the text
    //==========================

    private static Part text(String text) {
        return new Part(text, null);
    }

    private static Part user(String login) {
        return new Part(login, login);
    }

    private static Part user(User user) {
        return new Part(user.getDisplayNick(), user.getName());
    }

    private static void addInfoText(List<Part> parts, String infoText, User user) {
        Matcher matcher = Pattern.compile(
                "(?<!\\w)(?:" + Pattern.quote(user.getDisplayNick()) + "|" + Pattern.quote(user.getName()) + ")(?!\\w)",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS)
                .matcher(infoText);
        if (matcher.find()) {
            addText(parts, infoText.substring(0, matcher.start()));
            parts.add(new Part(matcher.group(), user.getName()));
            addText(parts, infoText.substring(matcher.end()));
        }
        else {
            parts.add(user(user));
            parts.add(text(": " + infoText));
        }
    }

    /**
     * Only the first argument can be the target, the name may also be part of
     * the action or of the reason.
     */
    private static void addCommand(List<Part> parts, String command, String target) {
        int start = command.indexOf(' ') + 1;
        if (target != null && start > 0 && command.startsWith(target, start)) {
            parts.add(text(command.substring(0, start)));
            parts.add(user(target));
            addText(parts, command.substring(start + target.length()));
        }
        else {
            parts.add(text(command));
        }
    }

    private static String getTarget(ModActionPayload data) {
        if (data.action instanceof ModActionPayload.Shoutout shoutout) {
            return shoutout.target;
        }
        if (data.action instanceof ModActionPayload.SuspiciousUpdate update) {
            return update.target;
        }
        return ModLogInfo.getTargetUsername(data);
    }

    private static void addMessage(List<Part> parts, String message) {
        if (!StringUtil.isNullOrEmpty(message)) {
            parts.add(text(": " + shorten(message)));
        }
    }

    private static void addSourceChannel(List<Part> parts, String channel) {
        if (!StringUtil.isNullOrEmpty(channel)) {
            parts.add(text(" (" + channel + ")"));
        }
    }

    private static void addText(List<Part> parts, String text) {
        if (!text.isEmpty()) {
            parts.add(text(text));
        }
    }

    private static String shorten(String text) {
        return StringUtil.shortenTo(StringUtil.removeLinebreakCharacters(text), MAX_TEXT_LENGTH);
    }

    private static String getSourceChannel(MsgTags tags) {
        return tags.isSharedMessage() ? tags.getSourceChannel() : null;
    }

    private static long getTime(MsgTags tags, long now) {
        return tags.isHistoricMsg() ? tags.getHistoricTimeStamp() : now;
    }

}
