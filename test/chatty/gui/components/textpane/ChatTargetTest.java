package chatty.gui.components.textpane;

import chatty.Room;
import chatty.User;
import chatty.gui.components.textpane.ChannelTextPane.Attribute;
import java.util.ArrayList;
import java.util.List;
import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.Element;
import javax.swing.text.SimpleAttributeSet;
import org.junit.Test;
import static org.junit.Assert.*;

public class ChatTargetTest {

    private static final long TIME = 1_000_000;
    private static final Room ROOM = Room.createRegular("#somestream");
    private static final User USER_A = new User("usera", ROOM);
    private static final User USER_B = new User("userb", ROOM);

    private final DefaultStyledDocument doc = new DefaultStyledDocument();

    @Test
    public void test_line_returnsLineWithId() throws BadLocationException {
        addLine("first", List.of(), Attribute.LINE_ID, 1L);
        addLine("second", List.of(), Attribute.LINE_ID, 2L);

        assertFound("first", new ChatTarget.Line(1));
        assertNotFound(new ChatTarget.Line(3));
    }

    @Test
    public void test_message_returnsMessageOfUser() throws BadLocationException {
        addLine("message", List.of(Attribute.USER, USER_A, Attribute.MSG_ID, "id-1"));
        addLine("other", List.of(Attribute.USER, USER_A, Attribute.MSG_ID, "id-2"));

        assertFound("message", new ChatTarget.Message("id-1"));
        assertNotFound(new ChatTarget.Message("id-3"));
    }

    @Test
    public void test_heldMessage_ignoresRegularMessageWithSameId() throws BadLocationException {
        addLine("held", List.of(Attribute.USER, USER_A, Attribute.ID_AUTOMOD, "id-1"));
        addLine("approved", List.of(Attribute.USER, USER_A, Attribute.MSG_ID, "id-1"));

        assertFound("held", new ChatTarget.HeldMessage("id-1"));
        assertNotFound(new ChatTarget.HeldMessage("id-2"));
    }

    @Test
    public void test_ban_returnsClosestBanOfSameUser() throws BadLocationException {
        addBan("early", USER_A, TIME - 9000);
        addBan("closest", USER_A, TIME + 100);
        addBan("other user", USER_B, TIME);
        addBan("late", USER_A, TIME + 9000);

        assertFound("closest", new ChatTarget.Ban(99, "usera", TIME));
    }

    @Test
    public void test_ban_laterBanOfSameUser_isNotFound() throws BadLocationException {
        addBan("later ban", USER_A, TIME + 60_000);

        assertNotFound(new ChatTarget.Ban(99, "usera", TIME));
    }

    @Test
    public void test_ban_withOwnLine_returnsOwnLine() throws BadLocationException {
        addBan("ban", USER_A, TIME);
        addLine("own line", List.of(), Attribute.LINE_ID, 99L);

        assertFound("own line", new ChatTarget.Ban(99, "usera", TIME));
    }

    @Test
    public void test_modAction_withOwnLine_returnsOwnLine() throws BadLocationException {
        addLine("own line", List.of(), Attribute.LINE_ID, 99L);
        addLine("command", List.of(), Attribute.COMMAND, "slow", Attribute.TIMESTAMP, TIME);

        assertFound("own line", new ChatTarget.ModAction(99, "slow", TIME));
    }

    @Test
    public void test_modAction_withoutOwnLine_returnsClosestLineForCommand() throws BadLocationException {
        addLine("early", List.of(), Attribute.COMMAND, "slow", Attribute.TIMESTAMP, TIME - 5000);
        addLine("closest", List.of(), Attribute.COMMAND, "slow", Attribute.TIMESTAMP, TIME - 100);
        addLine("other command", List.of(), Attribute.COMMAND, "clear", Attribute.TIMESTAMP, TIME);

        assertFound("closest", new ChatTarget.ModAction(99, "slow", TIME));
        assertNotFound(new ChatTarget.ModAction(99, "slow", TIME + 60_000));
        assertNotFound(new ChatTarget.ModAction(99, null, TIME));
    }

    //==========================
    // Helper
    //==========================
    private void assertFound(String expected, ChatTarget target) throws BadLocationException {
        Element line = target.find(lines());
        assertNotNull(line);
        int start = line.getStartOffset();
        assertEquals(expected, doc.getText(start, line.getEndOffset() - start).trim());
    }

    private void assertNotFound(ChatTarget target) {
        assertNull(target.find(lines()));
    }

    private List<Element> lines() {
        Element root = doc.getDefaultRootElement();
        List<Element> result = new ArrayList<>();
        for (int i = root.getElementCount() - 1; i >= 0; i--) {
            result.add(root.getElement(i));
        }
        return result;
    }

    private void addBan(String text, User user, long time) throws BadLocationException {
        addLine(text, List.of(Attribute.IS_BAN_MESSAGE, user), Attribute.TIMESTAMP, time);
    }

    private void addLine(String text, List<Object> textAttributes, Object... lineAttributes)
            throws BadLocationException {
        int start = doc.getLength();
        doc.insertString(start, text + "\n", attributes(textAttributes.toArray()));
        // Text inserted after a line would otherwise get its attributes
        doc.setParagraphAttributes(start, 1, attributes(lineAttributes), true);
        doc.setParagraphAttributes(doc.getLength(), 1, new SimpleAttributeSet(), true);
    }

    private static SimpleAttributeSet attributes(Object... keysAndValues) {
        SimpleAttributeSet result = new SimpleAttributeSet();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            result.addAttribute(keysAndValues[i], keysAndValues[i + 1]);
        }
        return result;
    }

}
