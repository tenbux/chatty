package chatty.gui.components.activity;

import chatty.gui.components.textpane.ChatTarget;
import java.util.List;
import java.util.stream.Collectors;

/**
 * One line in a channel's activity list.
 *
 * @param time When it happened, in milliseconds
 * @param kind What it can be filtered by
 * @param parts The text, split up so that names can be clicked
 * @param key The message ID for {@link Kind#AUTOMOD}, the login name for
 * {@link Kind#SUSPICIOUS}, otherwise null
 * @param isOwn Whether the local user did this
 * @param isUpdate Whether this is the outcome of a message held by AutoMod
 * @param target The line in chat this belongs to, null if there is none
 */
public record ActivityEntry(long time, Kind kind, List<Part> parts, String key,
                            boolean isOwn, boolean isUpdate, ChatTarget target) {

    /**
     * Creates an entry that doesn't belong to a line in chat.
     */
    public ActivityEntry(long time, Kind kind, List<Part> parts, String key,
                         boolean isOwn, boolean isUpdate) {
        this(time, kind, parts, key, isOwn, isUpdate, null);
    }

    /**
     * The names are stored in the "activityFeedHidden" setting.
     */
    public enum Kind {
        REDEEM("Redeems"),
        GIFT_SUB("Gift subs, per recipient"),
        GIFT_SUB_TOTAL("Gift sub totals"),
        SUB("Subs and resubs"),
        WATCH_STREAK("Watch streaks"),
        INCOMING_RAID("Incoming raids"),
        NOTICE("Other notices"),
        CHEER("Cheers"),
        OUTGOING_RAID("Outgoing raids"),
        AD("Ads"),
        MOD_ACTION("Mod actions"),
        AUTOMOD("AutoMod"),
        SUSPICIOUS("Suspicious users");

        public final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    /**
     * @param text The text to show
     * @param username The login name to open when clicked, null if this part
     * isn't clickable
     */
    public record Part(String text, String username) {
    }

    public String text() {
        return parts.stream().map(Part::text).collect(Collectors.joining());
    }

}
