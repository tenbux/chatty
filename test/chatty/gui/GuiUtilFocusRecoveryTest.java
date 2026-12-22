
package chatty.gui;

import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import javax.swing.JTextField;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GuiUtilFocusRecoveryTest {

    private static MouseEvent mouseEvent(int id, int modifiers, int button) {
        return new MouseEvent(new JTextField(), id, 0, modifiers, 1, 1, 1, false, button);
    }

    @Test
    public void test_isFocusingPress_plainLeftPress_returnsTrue() {
        assertTrue(GuiUtil.isFocusingPress(
                mouseEvent(MouseEvent.MOUSE_PRESSED, InputEvent.BUTTON1_DOWN_MASK, MouseEvent.BUTTON1)));
    }

    @Test
    public void test_isFocusingPress_release_returnsFalse() {
        assertFalse(GuiUtil.isFocusingPress(
                mouseEvent(MouseEvent.MOUSE_RELEASED, 0, MouseEvent.BUTTON1)));
    }

    @Test
    public void test_isFocusingPress_rightPress_returnsFalse() {
        assertFalse(GuiUtil.isFocusingPress(
                mouseEvent(MouseEvent.MOUSE_PRESSED, InputEvent.BUTTON3_DOWN_MASK, MouseEvent.BUTTON3)));
    }

    @Test
    public void test_isFocusingPress_cmdOrCtrlHeld_returnsFalse() {
        for (int modifier : new int[]{InputEvent.META_DOWN_MASK, InputEvent.CTRL_DOWN_MASK}) {
            assertFalse(GuiUtil.isFocusingPress(
                    mouseEvent(MouseEvent.MOUSE_PRESSED, InputEvent.BUTTON1_DOWN_MASK | modifier, MouseEvent.BUTTON1)));
        }
    }

}
