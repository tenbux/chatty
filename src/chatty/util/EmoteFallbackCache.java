
package chatty.util;

import chatty.Chatty;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.logging.Logger;

/**
 * Keeps the last response of each third-party emote request on disk, so the
 * emotes can still be loaded when the provider can't be reached.
 */
public class EmoteFallbackCache {

    private static final Logger LOGGER = Logger.getLogger(EmoteFallbackCache.class.getName());

    private static EmoteFallbackCache instance;

    private final Path dir;

    /**
     * @param dir The directory to store the files in, created when needed
     */
    public EmoteFallbackCache(Path dir) {
        this.dir = dir;
    }

    /**
     * @return The shared cache in Chatty's cache directory
     */
    public static synchronized EmoteFallbackCache get() {
        if (instance == null) {
            instance = new EmoteFallbackCache(Chatty.getPath(Chatty.PathType.CACHE).resolve("emotes"));
        }
        return instance;
    }

    /**
     * Get the stored response for a request that just failed.
     *
     * @param key Identifies the request
     * @param responseCode The response code of the failed request
     * @param label Shown in the log message
     * @return The stored response, or null if the response code means the
     * provider answered or nothing is stored
     */
    public String loadFallback(String key, int responseCode, String label) {
        if (!shouldUseFallback(responseCode)) {
            return null;
        }
        String json = load(key);
        if (json != null) {
            LOGGER.info("[" + label + "] Request failed (" + responseCode + "), using cached emotes");
        }
        return json;
    }

    /**
     * Whether a failed request with this response code should use cached
     * data. A 4xx means the provider answered (e.g. the channel has no
     * emotes there), so only connection errors and server errors qualify.
     *
     * @param responseCode The HTTP response code, 0 if there was no response
     * @return true if cached data should be used
     */
    public static boolean shouldUseFallback(int responseCode) {
        return responseCode == 0 || responseCode >= 500;
    }

    /**
     * @param key Identifies the request, any characters
     * @param json The response to store
     */
    public void save(String key, String json) {
        try {
            Files.createDirectories(dir);
            Files.writeString(file(key), json, StandardCharsets.UTF_8);
        }
        catch (IOException ex) {
            LOGGER.warning("Failed to save emote cache " + key + ": " + ex);
        }
    }

    /**
     * @param key Identifies the request, any characters
     * @return The stored response, or null if none is stored or it can't be
     * read
     */
    public String load(String key) {
        try {
            return Files.readString(file(key), StandardCharsets.UTF_8);
        }
        catch (NoSuchFileException ex) {
            return null;
        }
        catch (IOException ex) {
            LOGGER.warning("Failed to load emote cache " + key + ": " + ex);
            return null;
        }
    }

    private Path file(String key) {
        return dir.resolve(key.replaceAll("[^a-zA-Z0-9_-]", "_"));
    }

}
