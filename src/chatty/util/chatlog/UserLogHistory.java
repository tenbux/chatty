package chatty.util.chatlog;

import chatty.User;
import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

/**
 * Messages of a single user from the chat log of a channel, and how they fit
 * in with the messages from the current session.
 */
public class UserLogHistory {

    /**
     * Largest time difference in milliseconds between a logged and a current
     * message for them to be the same one. The log only has whole seconds and
     * the time the message was received, while messages from the chat history
     * have the time they were sent.
     */
    private static final long MAX_TIME_DIFFERENCE = 5000;

    private UserLogHistory() {
    }

    /**
     * Reads the newest messages of a user from the log.
     *
     * @param reader reads the log of the channel, not used for anything else
     * @param login the username, all lowercase
     * @param fromMs epoch milliseconds, inclusive
     * @param toMs epoch milliseconds, inclusive
     * @param zone zone the log timestamps were written in
     * @param maxMessages how many messages to return at most
     * @return the messages, from oldest to newest
     * @throws IOException if a log file cannot be read
     */
    public static List<User.TextMessage> read(ChannelLogReader reader, String login,
            long fromMs, long toMs, ZoneId zone, int maxMessages) throws IOException {
        Deque<User.TextMessage> messages = new ArrayDeque<>();
        reader.scanBetween(fromMs, toMs, line -> {
            if (LeaderboardLogLine.parse(line, zone) instanceof LeaderboardLogLine.ChatLine chat
                    && chat.key().equals(login)
                    && chat.timeMs() >= fromMs && chat.timeMs() <= toMs) {
                messages.add(new User.TextMessage(chat.timeMs(), chat.message(), chat.isAction(), null, null));
                if (messages.size() > maxMessages) {
                    messages.removeFirst();
                }
            }
        });
        return new ArrayList<>(messages);
    }

    /**
     * Adds the logged messages that are from before the current ones.
     *
     * @param logged messages from the log, from oldest to newest
     * @param current messages from the current session, from oldest to newest
     * @param maxMessages how many messages to fill up to at most
     * @return all current messages and the newest fitting logged ones, from
     * oldest to newest
     */
    public static List<User.Message> merge(List<User.TextMessage> logged,
            List<User.Message> current, int maxMessages) {
        List<User.Message> earlier = findEarlier(logged, current);
        int numFitting = Math.clamp(maxMessages - current.size(), 0, earlier.size());
        List<User.Message> result = new ArrayList<>(
                earlier.subList(earlier.size() - numFitting, earlier.size()));
        result.addAll(current);
        result.sort(Comparator.comparingLong(User.Message::getTime));
        return result;
    }

    private static List<User.Message> findEarlier(List<User.TextMessage> logged, List<User.Message> current) {
        List<User.TextMessage> unmatched = new ArrayList<>();
        for (User.Message message : current) {
            if (message instanceof User.TextMessage text) {
                unmatched.add(text);
            }
        }
        long oldestCurrent = unmatched.isEmpty() ? Long.MAX_VALUE : unmatched.getFirst().getTime();
        List<User.Message> earlier = new ArrayList<>();
        // From the newest, so that of several equal messages the later ones
        // are matched with the current ones and the earlier ones are kept.
        for (User.TextMessage message : logged.reversed()) {
            boolean isCurrent = removeSame(unmatched, message);
            if (!isCurrent && message.getTime() < oldestCurrent) {
                earlier.addFirst(message);
            }
        }
        return earlier;
    }

    /** Removes the newest message that is the same as the logged one. */
    private static boolean removeSame(List<User.TextMessage> messages, User.TextMessage logged) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            User.TextMessage message = messages.get(i);
            if (Math.abs(message.getTime() - logged.getTime()) <= MAX_TIME_DIFFERENCE
                    && message.action == logged.action
                    && message.text.equals(logged.text)) {
                messages.remove(i);
                return true;
            }
        }
        return false;
    }
}
