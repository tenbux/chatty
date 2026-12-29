
package chatty.gui.components.textpane;

import chatty.gui.components.textpane.ChannelTextPane.Attribute;
import chatty.util.StringUtil;
import chatty.util.api.eventsub.payloads.ModActionPayload;

import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.StyledDocument;
import java.util.Arrays;

/**
 * The "Approve" and "Deny" links behind a message held by AutoMod, and the note
 * that takes their place once the message has been handled.
 */
class AutoModLinks {

    /**
     * Removes the links from the given line, if there are any.
     *
     * @param doc The document the line belongs to
     * @param line The line of the held message
     * @throws BadLocationException if the line is not part of the document
     */
    static void remove(StyledDocument doc, Element line) throws BadLocationException {
        int start = -1;
        int end = -1;
        for (int i = 0; i < line.getElementCount(); i++) {
            Element element = line.getElement(i);
            if (element.getAttributes().isDefined(Attribute.AUTOMOD_LINKS)) {
                if (start == -1) {
                    start = element.getStartOffset();
                }
                end = element.getEndOffset();
            }
        }
        if (start == -1) {
            return;
        }
        // Removing the linebreak would merge this line with the next one
        end = Math.min(end, line.getEndOffset() - 1);
        doc.remove(start, end - start);
    }

    /**
     * Adds the outcome to the note behind a held message.
     *
     * @param existing The current note, may be null
     * @param data An approved, denied or expired AutoMod message
     * @return The new note, unchanged if it already contains this outcome
     */
    static String addOutcome(String existing, ModActionPayload data) {
        String outcome = switch (data.type) {
            case AUTOMOD_APPROVED -> "approved/@" + data.created_by;
            case AUTOMOD_DENIED -> "denied/@" + data.created_by;
            case AUTOMOD_EXPIRED -> "expired";
            default -> throw new IllegalArgumentException("Not an AutoMod outcome: " + data.type);
        };
        if (existing != null && Arrays.asList(existing.split(", ")).contains(outcome)) {
            return existing;
        }
        return StringUtil.append(existing, ", ", outcome);
    }

}
