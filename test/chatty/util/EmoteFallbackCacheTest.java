package chatty.util;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * When an emote provider can't be reached, the last emotes received from it
 * are used, so they don't disappear until the provider is back.
 */
public class EmoteFallbackCacheTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Path dir;
    private EmoteFallbackCache cache;

    @Before
    public void setUp() throws Exception {
        dir = folder.newFolder("emotes").toPath();
        cache = new EmoteFallbackCache(dir);
    }

    @Test
    public void test_load_afterSave_returnsJson() {
        cache.save("bttv_global", "{\"a\":1}");
        assertEquals("{\"a\":1}", cache.load("bttv_global"));
    }

    @Test
    public void test_load_missingKey_null() {
        assertNull(cache.load("nothing"));
    }

    @Test
    public void test_load_keyWithUnsafeChars_staysInDir() throws Exception {
        cache.save("../x/y", "j");
        assertEquals("j", cache.load("../x/y"));
        try (var files = Files.walk(folder.getRoot().toPath())) {
            assertTrue(files.filter(Files::isRegularFile).allMatch(p -> p.getParent().equals(dir)));
        }
    }

    @Test
    public void test_load_dirMissing_createdOnSave() {
        EmoteFallbackCache nested = new EmoteFallbackCache(dir.resolve("sub"));
        nested.save("k", "v");
        assertEquals("v", nested.load("k"));
    }

    @Test
    public void test_loadFallback_noResponse_returnsCached() {
        cache.save("k", "v");
        assertEquals("v", cache.loadFallback("k", 0, "Test"));
    }

    @Test
    public void test_loadFallback_notFound_null() {
        cache.save("k", "v");
        assertNull(cache.loadFallback("k", 404, "Test"));
    }

    @Test
    public void test_shouldUseFallback_codes() {
        assertTrue(EmoteFallbackCache.shouldUseFallback(0));
        assertTrue(EmoteFallbackCache.shouldUseFallback(503));
        assertFalse(EmoteFallbackCache.shouldUseFallback(200));
        assertFalse(EmoteFallbackCache.shouldUseFallback(404));
        assertFalse(EmoteFallbackCache.shouldUseFallback(429));
    }

}
