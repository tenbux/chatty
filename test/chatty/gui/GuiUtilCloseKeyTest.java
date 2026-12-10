package chatty.gui;

import chatty.util.MiscUtil;
import java.awt.GraphicsEnvironment;
import java.awt.event.KeyEvent;
import javax.swing.InputMap;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JRootPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import org.junit.Assume;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

/**
 * Escape closes dialogs everywhere; on macOS Cmd+W must close them as well,
 * bound to the same action.
 */
public class GuiUtilCloseKeyTest {

    private static final KeyStroke ESCAPE = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);

    private static void assertCloseKeys(JRootPane root) {
        InputMap map = root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        Object escapeAction = map.get(ESCAPE);
        assertNotNull(escapeAction);
        if (MiscUtil.OS_MAC) {
            assertEquals(escapeAction, map.get(GuiUtil.MAC_CLOSE_STROKE));
        }
    }

    @Test
    public void test_installEscapeCloseOperation_dialog_bindsEscapeAndCmdWOnMac() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        SwingUtilities.invokeAndWait(() -> {
            JDialog dialog = new JDialog();
            GuiUtil.installEscapeCloseOperation(dialog);
            assertCloseKeys(dialog.getRootPane());
            dialog.dispose();
        });
    }

    @Test
    public void test_installEscapeCloseOperation_frame_bindsEscapeAndCmdWOnMac() throws Exception {
        Assume.assumeFalse(GraphicsEnvironment.isHeadless());
        SwingUtilities.invokeAndWait(() -> {
            JFrame frame = new JFrame();
            GuiUtil.installEscapeCloseOperation(frame);
            assertCloseKeys(frame.getRootPane());
            frame.dispose();
        });
    }

}
