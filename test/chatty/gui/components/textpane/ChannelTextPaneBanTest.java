
package chatty.gui.components.textpane;

import chatty.Room;
import chatty.SettingsManager;
import chatty.User;
import chatty.gui.MainGui;
import chatty.gui.StyleManager;
import chatty.util.settings.Settings;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.text.Element;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import org.junit.Test;
import sun.misc.Unsafe;

/**
 * Ban lines printed by the actual chat, instead of ones made for the test.
 */
public class ChannelTextPaneBanTest {

    @Test
    public void test_ban_withTimestamps_isFound() throws Exception {
        assertBanFound(true);
    }

    @Test
    public void test_ban_withoutTimestamps_isFound() throws Exception {
        assertBanFound(false);
    }

    @Test
    public void test_repeatedBan_withoutTimestamps_isFound() throws Exception {
        assertBanFound(false, 2);
    }

    private static void assertBanFound(boolean isTimestampEnabled) throws Exception {
        assertBanFound(isTimestampEnabled, 1);
    }

    private static void assertBanFound(boolean isTimestampEnabled, int count) throws Exception {
        MainGui main = createUninitialized(MainGui.class);
        Throwable[] error = new Throwable[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                Settings settings = createDefaultSettings();
                settings.setBoolean("showBanMessages", true);
                settings.setBoolean("combineBanMessages", true);
                if (!isTimestampEnabled) {
                    settings.setString("timestamp", "off");
                }
                ChannelTextPane pane = new ChannelTextPane(main, new StyleManager(settings),
                        ChannelTextPane.Type.REGULAR, true, false);
                pane.setScrollPane(new JScrollPane(pane));
                User user = new User("usera", Room.createRegular("#somestream"));
                pane.printLine("before");
                for (int i = 0; i < count; i++) {
                    pane.userBanned(user, 600, null, null);
                }
                pane.printLine("after");

                List<Element> lines = new ArrayList<>();
                Element root = pane.getDocument().getDefaultRootElement();
                for (int i = root.getElementCount() - 1; i >= 0; i--) {
                    lines.add(root.getElement(i));
                }
                Element line = new ChatTarget.Ban(99, "usera", System.currentTimeMillis()).find(lines);
                assertNotNull(pane.getText(), line);
                int start = line.getStartOffset();
                String text = pane.getDocument().getText(start, line.getEndOffset() - start);
                assertTrue(text, text.contains("has been timed out"));
            } catch (Throwable ex) {
                error[0] = ex;
            }
        });
        if (error[0] != null) {
            throw new AssertionError(error[0]);
        }
    }

    /**
     * The regular constructor would access the actual settings directory.
     */
    private static Settings createDefaultSettings() throws Exception {
        Settings settings = new Settings("", null);
        SettingsManager manager = createUninitialized(SettingsManager.class);
        setField(manager, "settings", settings);
        setField(manager, "defaultHotkeys", new ArrayList<>());
        manager.defineSettings();
        return settings;
    }

    private static void setField(SettingsManager manager, String name, Object value) throws Exception {
        Field field = SettingsManager.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(manager, value);
    }

    /**
     * For classes whose constructor does more than a test should, like opening
     * the main window.
     */
    private static <T> T createUninitialized(Class<T> type) throws Exception {
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

}
