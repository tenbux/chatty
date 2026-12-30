
package chatty.util.api.pointsfeed;

import chatty.util.JSONUtil;
import java.util.logging.Logger;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

/**
 * An ad break starting in a channel.
 *
 * @param seconds The length of the ad break, or 0 if unknown
 * @param serverTime When the message was sent, only for telling ad breaks
 * apart, or null if unknown
 */
public record AdStart(int seconds, String serverTime) {

    private static final Logger LOGGER = Logger.getLogger(AdStart.class.getName());

    /**
     * Reads a message of the video playback topic.
     *
     * @param pubsubJson The JSON text of the message
     * @return The ad start, or null if the message is invalid or about
     * something else
     */
    public static AdStart decode(String pubsubJson) {
        if (pubsubJson == null) {
            return null;
        }
        Object root;
        try {
            root = new JSONParser().parse(pubsubJson);
        }
        catch (ParseException ex) {
            LOGGER.warning("Invalid video playback message (position " + ex.getPosition() + ")");
            return null;
        }
        if (!(root instanceof JSONObject message) || !"commercial".equals(message.get("type"))) {
            return null;
        }
        Object serverTime = message.get("server_time");
        return new AdStart(
                Math.max(0, JSONUtil.getInteger(message, "length", 0)),
                serverTime == null ? null : serverTime.toString());
    }

    /**
     * @return The text to show for the ad start
     */
    public String text() {
        return seconds > 0
                ? String.format("Ad break started (%ds)", seconds)
                : "Ad break started";
    }

}
