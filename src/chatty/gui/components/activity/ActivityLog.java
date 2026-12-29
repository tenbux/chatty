package chatty.gui.components.activity;

import chatty.gui.components.activity.ActivityEntry.Kind;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The newest activity of one channel, sorted by time. Not thread-safe, must
 * only be used in the EDT.
 */
public class ActivityLog {

    private static final int MAX_ENTRIES = 300;

    private final List<ActivityEntry> entries = new ArrayList<>();

    /**
     * Separate from the entries, so that a user isn't listed again once their
     * entry has been pushed out by newer ones.
     */
    private final Set<String> listedSuspiciousUsers = new HashSet<>();

    /**
     * Kinds instead of a single flag, so that a changed filter also applies to
     * what has already arrived.
     */
    private final Set<Kind> unread = EnumSet.noneOf(Kind.class);

    /**
     * Adds an entry, or updates the held message it is the outcome of.
     *
     * @param entry The entry
     * @param isIgnored Whether the event is ignored. An ignored outcome still
     * updates a held message that is already listed.
     * @param isPanelOpen Whether the user can see the list, so the entry
     * doesn't count as unread
     * @return true if the list changed
     */
    public boolean add(ActivityEntry entry, boolean isIgnored, boolean isPanelOpen) {
        int existing = findAutoMod(entry);
        if (existing != -1) {
            // The hold and its outcome can arrive in either order
            if (entry.isUpdate()) {
                entries.set(existing, new ActivityEntry(entries.get(existing).time(), entry.kind(),
                        entry.parts(), entry.key(), entry.isOwn(), true, entry.target()));
            }
            return entry.isUpdate();
        }
        if (isIgnored) {
            return false;
        }
        if (entry.kind() == Kind.SUSPICIOUS && listedSuspiciousUsers.contains(entry.key())) {
            return false;
        }
        int index = getInsertIndex(entry.time());
        if (index == 0 && entries.size() >= MAX_ENTRIES) {
            return false;
        }
        entries.add(index, entry);
        if (entries.size() > MAX_ENTRIES) {
            entries.remove(0);
        }
        if (entry.kind() == Kind.SUSPICIOUS) {
            listedSuspiciousUsers.add(entry.key());
        }
        if (!entry.isOwn() && !isPanelOpen) {
            unread.add(entry.kind());
        }
        return true;
    }

    private int findAutoMod(ActivityEntry entry) {
        if (entry.kind() == Kind.AUTOMOD && entry.key() != null) {
            for (int i = entries.size() - 1; i >= 0; i--) {
                ActivityEntry other = entries.get(i);
                if (other.kind() == Kind.AUTOMOD && entry.key().equals(other.key())) {
                    return i;
                }
            }
        }
        return -1;
    }

    private int getInsertIndex(long time) {
        int index = entries.size();
        while (index > 0 && entries.get(index - 1).time() > time) {
            index--;
        }
        return index;
    }

    /**
     * @param hidden The kinds to leave out
     * @return A new list, oldest first
     */
    public List<ActivityEntry> getEntries(Set<Kind> hidden) {
        List<ActivityEntry> result = new ArrayList<>();
        for (ActivityEntry entry : entries) {
            if (!hidden.contains(entry.kind())) {
                result.add(entry);
            }
        }
        return result;
    }

    /**
     * @param hidden The kinds that don't count
     * @return true if something arrived since the user last saw the list
     */
    public boolean hasUnread(Set<Kind> hidden) {
        return !hidden.containsAll(unread);
    }

    public void markRead() {
        unread.clear();
    }

    /**
     * Removes everything, for when the list is used for a different channel.
     */
    public void clear() {
        entries.clear();
        listedSuspiciousUsers.clear();
        unread.clear();
    }

}
