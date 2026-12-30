
package chatty.gui.components.textpane;

import chatty.gui.components.textpane.ChannelTextPane.Attribute;
import chatty.util.irc.MsgTags.Link;
import org.junit.Test;

import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.Element;
import javax.swing.text.SimpleAttributeSet;

import static org.junit.Assert.*;

public class SnoozeLinkTest {

    private static final String AD = "Ad in 58s (120s long) ";

    private final DefaultStyledDocument doc = new DefaultStyledDocument();

    private void append(String text) throws BadLocationException {
        doc.insertString(doc.getLength(), text, new SimpleAttributeSet());
    }

    private void appendLink(Link.Type type, String target, String label) throws BadLocationException {
        SimpleAttributeSet style = new SimpleAttributeSet();
        style.addAttribute(Attribute.GENERAL_LINK, new Link(type, target, label));
        doc.insertString(doc.getLength(), label, style);
    }

    private Element line(int index) {
        return doc.getDefaultRootElement().getElement(index);
    }

    private String text() throws BadLocationException {
        return doc.getText(0, doc.getLength());
    }

    @Test
    public void should_removeOnlyLink_when_otherLinesFollow() throws BadLocationException {
        append("before\n" + AD);
        appendLink(Link.Type.SNOOZE_AD, "1", "Snooze 3/3");
        append("\nafter");

        assertTrue(SnoozeLink.remove(doc, line(1), "1"));

        assertEquals("before\n" + AD + "\nafter", text());
    }

    @Test
    public void should_removeOnlyLink_when_itIsAtTheEnd() throws BadLocationException {
        append(AD);
        appendLink(Link.Type.SNOOZE_AD, "1", "Snooze");

        assertTrue(SnoozeLink.remove(doc, line(0), "1"));

        assertEquals(AD, text());
    }

    @Test
    public void should_keepLink_when_itBelongsToAnotherOffer() throws BadLocationException {
        append(AD);
        appendLink(Link.Type.SNOOZE_AD, "2", "Snooze");

        assertFalse(SnoozeLink.remove(doc, line(0), "1"));

        assertEquals(AD + "Snooze", text());
    }

    @Test
    public void should_keepLink_when_itIsAnotherTypeWithTheSameTarget() throws BadLocationException {
        append("Error ");
        appendLink(Link.Type.RESEND, "1", "Resend");

        assertFalse(SnoozeLink.remove(doc, line(0), "1"));

        assertEquals("Error Resend", text());
    }

    @Test
    public void should_ignoreLink_when_clickOpensContextMenu() {
        Link link = new Link(Link.Type.SNOOZE_AD, "1", "Snooze");

        assertFalse(LinkController.isLinkClick(link, true));
        assertTrue(LinkController.isLinkClick(link, false));
    }

}
