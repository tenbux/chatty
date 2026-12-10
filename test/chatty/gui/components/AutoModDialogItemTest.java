package chatty.gui.components;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * An expired hold can no longer be approved or denied, so the dialog must
 * treat it as handled and label it as expired.
 */
public class AutoModDialogItemTest {

    @Test
    public void test_setStatus_expired_isHandledAndLabeled() {
        AutoModDialog.Item item = new AutoModDialog.Item(null, null);

        item.setStatus(AutoModDialog.Item.STATUS_EXPIRED);

        assertTrue(item.isHandled());
        assertEquals("Expired", item.getStatusText());
    }

}
