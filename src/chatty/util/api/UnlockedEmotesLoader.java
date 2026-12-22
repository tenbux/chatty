
package chatty.util.api;

import chatty.util.StringUtil;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Loads the Twitch emotes the user has unlocked (e.g. Hype Train, rewards or
 * Legendary Emotes). The result is only delivered once all pages have been
 * received, so that a failed request doesn't replace a complete list with a
 * partial one.
 * 
 * This class is thread-safe.
 */
public class UnlockedEmotesLoader {
    
    private static final Logger LOGGER = Logger.getLogger(UnlockedEmotesLoader.class.getName());
    
    private static final int MAX_PAGES = 200;
    
    /**
     * If a response hasn't arrived after this time it is assumed to have been
     * lost, so that it doesn't prevent loading for the rest of the session.
     */
    private static final long RESPONSE_TIMEOUT_MS = 2 * 60 * 1000;
    
    public interface PageRequester {
        
        /**
         * Request a single page.
         * 
         * @param userId
         * @param token
         * @param cursor The cursor of the page, or null for the first page
         * @param listener Receives the response
         */
        void request(String userId, String token, String cursor, PageListener listener);
    }
    
    public interface PageListener {
        
        /**
         * @param json The response, or null if the request failed
         */
        void result(String json);
    }
    
    private static class Run {
        
        final String userId;
        final String token;
        final Map<String, Emoticon> emotesById = new HashMap<>();
        final Set<String> cursors = new HashSet<>();
        long lastRequestTime;
        
        Run(String userId, String token) {
            this.userId = userId;
            this.token = token;
        }
    }
    
    private final PageRequester requester;
    private final Consumer<EmoticonUpdate> listener;
    
    /**
     * The run currently waiting for a response, or null if there is none.
     */
    private Run currentRun;
    private String lastUserId;
    
    public UnlockedEmotesLoader(PageRequester requester, Consumer<EmoticonUpdate> listener) {
        this.requester = requester;
        this.listener = listener;
    }
    
    /**
     * Load the emotes for the given user, replacing the previous ones once
     * finished. Emotes of a different user are removed immediately. Does
     * nothing if already loading for the same login, or if there is no login.
     * 
     * @param userId
     * @param token 
     */
    public synchronized void load(String userId, String token) {
        if (StringUtil.isNullOrEmpty(userId) || StringUtil.isNullOrEmpty(token)) {
            return;
        }
        if (lastUserId != null && !lastUserId.equals(userId)) {
            clear();
        }
        /**
         * QueuedApi drops requests that are equal to a pending one, so
         * restarting would ignore the pending response and never get another.
         */
        if (currentRun != null
                && currentRun.userId.equals(userId)
                && currentRun.token.equals(token)
                && System.currentTimeMillis() - currentRun.lastRequestTime < RESPONSE_TIMEOUT_MS) {
            return;
        }
        lastUserId = userId;
        currentRun = new Run(userId, token);
        requestPage(currentRun, null);
    }
    
    /**
     * Remove all emotes and ignore any pending response.
     */
    public synchronized void clear() {
        currentRun = null;
        lastUserId = null;
        deliver(new HashSet<>());
    }
    
    private void requestPage(Run run, String cursor) {
        run.lastRequestTime = System.currentTimeMillis();
        requester.request(run.userId, run.token, cursor, json -> pageReceived(run, json));
    }
    
    private synchronized void pageReceived(Run run, String json) {
        if (run != currentRun) {
            return;
        }
        Set<Emoticon> emotes = EmoticonParsing.parseUnlockedEmotes(json);
        if (emotes == null) {
            abort("request failed");
            return;
        }
        for (Emoticon emote : emotes) {
            run.emotesById.put(emote.stringId, emote);
        }
        String cursor = Requests.getCursor(json);
        if (cursor == null) {
            currentRun = null;
            LOGGER.info(String.format("Loaded %d unlocked emotes (%d pages)",
                    run.emotesById.size(), run.cursors.size() + 1));
            deliver(new HashSet<>(run.emotesById.values()));
        }
        else if (!run.cursors.add(cursor)) {
            abort("repeated cursor");
        }
        else if (run.cursors.size() >= MAX_PAGES) {
            abort("too many pages");
        }
        else {
            requestPage(run, cursor);
        }
    }
    
    private void abort(String reason) {
        currentRun = null;
        LOGGER.warning("Loading unlocked emotes aborted: " + reason);
    }
    
    private void deliver(Set<Emoticon> emotes) {
        listener.accept(new EmoticonUpdate.Builder(emotes)
                .setSource(EmoticonUpdate.Source.HELIX_USER)
                .build());
    }
    
}
