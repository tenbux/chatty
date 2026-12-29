
package chatty.gui.components.textpane;

import chatty.Room;
import chatty.User;
import chatty.gui.components.textpane.ChannelTextPane.Attribute;
import chatty.util.api.eventsub.payloads.ModActionPayload;
import chatty.util.irc.MsgTags.Link;
import org.junit.Test;

import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.Element;
import javax.swing.text.SimpleAttributeSet;

import static org.junit.Assert.*;

public class AutoModLinksTest {

    private static final User USER = new User("abc", Room.createRegular("#source"));
    private static final String HELD = "[AutoMod] <abc> held text";

    private final DefaultStyledDocument doc = new DefaultStyledDocument();

    private void append(String text, Object... attributes) throws BadLocationException {
        SimpleAttributeSet style = new SimpleAttributeSet();
        for (int i = 0; i < attributes.length; i += 2) {
            style.addAttribute(attributes[i], attributes[i + 1]);
        }
        doc.insertString(doc.getLength(), text, style);
    }

    private void appendHeldMessage() throws BadLocationException {
        append("[AutoMod] <abc> ", Attribute.USER, USER, Attribute.ID_AUTOMOD, "id1");
        append("held text");
    }

    private void appendLinks() throws BadLocationException {
        append("  ", Attribute.AUTOMOD_LINKS, true);
        append("Approve", Attribute.AUTOMOD_LINKS, true,
                Attribute.GENERAL_LINK, new Link(Link.Type.AUTOMOD_APPROVE, "id1", "Approve"));
        append("   ", Attribute.AUTOMOD_LINKS, true);
        append("Deny", Attribute.AUTOMOD_LINKS, true,
                Attribute.GENERAL_LINK, new Link(Link.Type.AUTOMOD_DENY, "id1", "Deny"));
    }

    private Element line(int index) {
        return doc.getDefaultRootElement().getElement(index);
    }

    private String text() throws BadLocationException {
        return doc.getText(0, doc.getLength());
    }

    private String messageText(Element line) throws BadLocationException {
        int[] offsets = Util.getMessageOffsets(line);
        return doc.getText(offsets[0], offsets[1] - offsets[0]);
    }

    private static ModActionPayload outcome(String action, String moderator) {
        return new ModActionPayload(action, moderator, null, "source", null);
    }

    @Test
    public void should_removeOnlyLinks_when_heldMessageIsLastLine() throws BadLocationException {
        append("before\n");
        appendHeldMessage();
        appendLinks();

        AutoModLinks.remove(doc, line(1));

        assertEquals("before\n" + HELD, text());
    }

    @Test
    public void should_removeOnlyLinks_when_otherLinesFollow() throws BadLocationException {
        appendHeldMessage();
        appendLinks();
        append("\nafter");

        AutoModLinks.remove(doc, line(0));

        assertEquals(HELD + "\nafter", text());
    }

    @Test
    public void should_keepLinebreak_when_itHasTheLinkAttribute() throws BadLocationException {
        appendHeldMessage();
        appendLinks();
        append("\n", Attribute.AUTOMOD_LINKS, true);
        append("after");

        AutoModLinks.remove(doc, line(0));

        assertEquals(HELD + "\nafter", text());
    }

    @Test
    public void should_keepAppendedInfo_when_itFollowsTheLinks() throws BadLocationException {
        appendHeldMessage();
        appendLinks();
        append(" (banned)", Attribute.IS_APPENDED_INFO, true);

        AutoModLinks.remove(doc, line(0));

        assertEquals(HELD + " (banned)", text());
    }

    @Test
    public void should_keepOtherLinks_when_lineHasNoAutoModLinks() throws BadLocationException {
        append("Error ");
        append("Resend", Attribute.GENERAL_LINK, new Link(Link.Type.RESEND, "id1", "Resend"));

        AutoModLinks.remove(doc, line(0));

        assertEquals("Error Resend", text());
    }

    @Test
    public void should_excludeLinksFromMessage_when_nothingIsAppended() throws BadLocationException {
        appendHeldMessage();
        appendLinks();

        // getMessageOffsets skips one character, which regular messages use as
        // separator, but held messages don't have
        assertEquals("eld text", messageText(line(0)));
    }

    @Test
    public void should_excludeLinksFromMessage_when_infoIsAppended() throws BadLocationException {
        appendHeldMessage();
        appendLinks();
        append(" (banned)", Attribute.IS_APPENDED_INFO, true);

        assertEquals("eld text", messageText(line(0)));
    }

    @Test
    public void should_nameModerator_when_approvedOrDenied() {
        assertEquals("approved/@mod",
                AutoModLinks.addOutcome(null, outcome("approved_automod_message", "mod")));
        assertEquals("denied/@mod",
                AutoModLinks.addOutcome(null, outcome("denied_automod_message", "mod")));
    }

    @Test
    public void should_notNameModerator_when_expired() {
        assertEquals("expired",
                AutoModLinks.addOutcome(null, outcome("automod_message_expired", "")));
    }

    @Test
    public void should_addOutcomeOnce_when_receivedTwice() {
        ModActionPayload approved = outcome("approved_automod_message", "bob");
        String note = AutoModLinks.addOutcome(null, approved);

        assertEquals("approved/@bob", AutoModLinks.addOutcome(note, approved));
    }

    @Test
    public void should_addBothOutcomes_when_moderatorNamesOverlap() {
        assertEquals("approved/@bobby, approved/@bob",
                AutoModLinks.addOutcome("approved/@bobby", outcome("approved_automod_message", "bob")));
    }

    @Test
    public void should_ignoreAutoModLinks_when_clickOpensContextMenu() {
        assertFalse(LinkController.isLinkClick(new Link(Link.Type.AUTOMOD_APPROVE, "id1", "Approve"), true));
        assertFalse(LinkController.isLinkClick(new Link(Link.Type.AUTOMOD_DENY, "id1", "Deny"), true));
    }

    @Test
    public void should_acceptLinks_when_clickIsRegularOrLinkIsHarmless() {
        assertTrue(LinkController.isLinkClick(new Link(Link.Type.AUTOMOD_DENY, "id1", "Deny"), false));
        assertTrue(LinkController.isLinkClick(new Link(Link.Type.JOIN, "#source", "Join"), true));
    }

    @Test
    public void should_treatExpiredAsAutoModAction() {
        assertTrue(ModLogInfo.isAutoModAction(outcome("automod_message_expired", "")));
    }

}
