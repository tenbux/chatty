package chatty.gui.components.textpane;

import chatty.User;
import chatty.gui.components.textpane.ChannelTextPane.Attribute;
import java.util.function.Predicate;
import javax.swing.text.AttributeSet;
import javax.swing.text.Element;

/**
 * Describes a line in chat, so that it can be looked up later. The line may not
 * be there yet, or not anymore.
 */
public sealed interface ChatTarget {

    /**
     * How far apart an event and the line for it can be. Bans of the same user
     * within 10 seconds share one line, which keeps the time of the first.
     */
    long MAX_TIME_DIFFERENCE = 15 * 1000;

    /**
     * @param lines The lines to search
     * @return The line, or null if there is none
     */
    Element find(Iterable<Element> lines);

    /**
     * @param lineId The ID the line was printed with
     */
    record Line(long lineId) implements ChatTarget {

        @Override
        public Element find(Iterable<Element> lines) {
            return findFirst(lines, line -> line.getAttributes().containsAttribute(Attribute.LINE_ID, lineId));
        }
    }

    /**
     * @param msgId The ID of a regular chat message
     */
    record Message(String msgId) implements ChatTarget {

        @Override
        public Element find(Iterable<Element> lines) {
            return findFirst(lines, line -> hasUserAttribute(line, Attribute.MSG_ID, msgId));
        }
    }

    /**
     * @param msgId The ID of a message held by AutoMod
     */
    record HeldMessage(String msgId) implements ChatTarget {

        @Override
        public Element find(Iterable<Element> lines) {
            return findFirst(lines, line -> hasUserAttribute(line, Attribute.ID_AUTOMOD, msgId));
        }
    }

    /**
     * @param lineId The ID of the mod action's own line, if it was printed
     * @param login The name of the banned or timed out user
     * @param time When it happened, in milliseconds
     */
    record Ban(long lineId, String login, long time) implements ChatTarget {

        @Override
        public Element find(Iterable<Element> lines) {
            Element ownLine = new Line(lineId).find(lines);
            return ownLine != null ? ownLine : findClosest(lines, time, line -> {
                Object user = line.getElement(0).getAttributes().getAttribute(Attribute.IS_BAN_MESSAGE);
                return user instanceof User bannedUser && bannedUser.getName().equals(login);
            });
        }
    }

    /**
     * @param lineId The ID of the mod action's own line, if it was printed
     * @param command The command, for finding the info line the name of the
     * moderator was added to
     * @param time When it happened, in milliseconds
     */
    record ModAction(long lineId, String command, long time) implements ChatTarget {

        @Override
        public Element find(Iterable<Element> lines) {
            Element ownLine = new Line(lineId).find(lines);
            if (ownLine != null || command == null) {
                return ownLine;
            }
            return findClosest(lines, time,
                    line -> line.getAttributes().containsAttribute(Attribute.COMMAND, command));
        }
    }

    private static boolean hasUserAttribute(Element line, Attribute key, String value) {
        Element user = ChannelTextPane.getUserElementFromLine(line, false);
        return user != null && value != null && user.getAttributes().containsAttribute(key, value);
    }

    private static Element findFirst(Iterable<Element> lines, Predicate<Element> isMatching) {
        for (Element line : lines) {
            if (isMatching.test(line)) {
                return line;
            }
        }
        return null;
    }

    private static Element findClosest(Iterable<Element> lines, long time, Predicate<Element> isMatching) {
        Element closest = null;
        long closestDifference = MAX_TIME_DIFFERENCE;
        for (Element line : lines) {
            long difference = Math.abs(getTime(line) - time);
            if (difference < closestDifference && isMatching.test(line)) {
                closest = line;
                closestDifference = difference;
            }
        }
        return closest;
    }

    private static long getTime(Element line) {
        AttributeSet attributes = line.getAttributes();
        return attributes.getAttribute(Attribute.TIMESTAMP) instanceof Long time ? time : 0;
    }

}
