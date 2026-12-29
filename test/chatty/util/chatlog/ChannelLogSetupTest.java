package chatty.util.chatlog;

import chatty.util.settings.Settings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ChannelLogSetupTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Settings settings;

    @Before
    public void setUp() {
        settings = new Settings("", null);
        settings.addBoolean("logMessage", true);
        settings.addString("logMessageTemplate", "template");
        settings.addString("logTimestamp", "[yyyy-MM-dd HH:mm:ss]");
        settings.addString("logSplit", "daily");
        settings.addBoolean("logSubdirectories", false);
    }

    @Test
    public void test_findUnsupportedReason_defaults_isSupported() {
        assertNull(ChannelLogSetup.findUnsupportedReason(settings, true));
        settings.setString("logTimestamp", "[yyyy-MM-dd HH:mm:ssXXX]");
        assertNull(ChannelLogSetup.findUnsupportedReason(settings, true));
    }

    @Test
    public void test_findUnsupportedReason_notLogged_givesReason() {
        assertNotNull(ChannelLogSetup.findUnsupportedReason(settings, false));
        settings.setBoolean("logMessage", false);
        assertNotNull(ChannelLogSetup.findUnsupportedReason(settings, true));
    }

    @Test
    public void test_findUnsupportedReason_customTimestamp_givesReason() {
        settings.setString("logTimestamp", "[HH:mm:ss]");
        assertNotNull(ChannelLogSetup.findUnsupportedReason(settings, true));
    }

    @Test
    public void test_findUnsupportedReason_customTemplate_givesReason() {
        settings.setString("logMessageTemplate", "other");
        assertNotNull(ChannelLogSetup.findUnsupportedReason(settings, true));
    }

    @Test
    public void test_createReader_subdirectories_readsFromChannelFolder() throws IOException {
        settings.setBoolean("logSubdirectories", true);
        Path dir = Files.createDirectory(folder.getRoot().toPath().resolve("#testchan"));
        Files.writeString(dir.resolve("2026-10-02_#testchan.log"), "line\n");
        List<String> lines = new ArrayList<>();
        ChannelLogSetup.createReader(settings, folder.getRoot().toPath(), "#testchan", ZoneId.of("UTC"))
                .scanBetween(0, Long.MAX_VALUE, lines::add);
        assertEquals(List.of("line"), lines);
    }

    @Test
    public void test_createReader_noLogFolder_returnsNull() {
        assertNull(ChannelLogSetup.createReader(settings, null, "#testchan", ZoneId.of("UTC")));
    }
}
