
package chatty.gui.components.textpane;

import chatty.gui.components.textpane.ChannelTextPane.Attribute;
import chatty.util.irc.MsgTags;

import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.StyledDocument;

/**
 * The link to snooze an ad, behind the line that announces the ad.
 */
class SnoozeLink {

    /**
     * Removes the link from the given line, if it has the link for this offer.
     *
     * @param doc The document the line belongs to
     * @param line The line
     * @param offerId The offer the link belongs to
     * @return true if the link was removed
     * @throws BadLocationException if the line is not part of the document
     */
    static boolean remove(StyledDocument doc, Element line, String offerId) throws BadLocationException {
        for (int i = 0; i < line.getElementCount(); i++) {
            Element element = line.getElement(i);
            if (element.getAttributes().getAttribute(Attribute.GENERAL_LINK) instanceof MsgTags.Link link
                    && link.type() == MsgTags.Link.Type.SNOOZE_AD
                    && link.target().equals(offerId)) {
                int start = element.getStartOffset();
                // Removing the linebreak would merge this line with the next one
                int end = Math.min(element.getEndOffset(), line.getEndOffset() - 1);
                doc.remove(start, end - start);
                return true;
            }
        }
        return false;
    }

}
