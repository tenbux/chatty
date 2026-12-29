
package chatty.util.api.pointsfeed;

import chatty.util.JSONUtil;
import chatty.util.StringUtil;
import java.util.logging.Logger;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

/**
 * A viewer redeeming one of the channel's custom channel point rewards.
 *
 * @param id Unique for each redemption
 * @param channelId The Twitch id of the channel
 * @param login The login name of the user
 * @param displayName The display name of the user, or the login name if missing
 * @param rewardId Identifies the reward, also sent with chat messages
 * @param title The name of the reward
 * @param cost The cost in channel points
 * @param text The text entered by the user, empty if the reward requires text
 * but it wasn't included, or null if the redemption has no text
 */
public record RewardRedemption(String id, String channelId, String login,
        String displayName, String rewardId, String title, int cost, String text) {

    private static final Logger LOGGER = Logger.getLogger(RewardRedemption.class.getName());

    /**
     * Reads a message of the community points topic.
     *
     * @param pubsubJson The JSON text of the message
     * @return The redemption, or null if the message is invalid or isn't about
     * the redemption of a custom reward
     */
    public static RewardRedemption decode(String pubsubJson) {
        if (pubsubJson == null) {
            return null;
        }
        Object root;
        try {
            root = new JSONParser().parse(pubsubJson);
        }
        catch (ParseException ex) {
            // The message may contain text from users, so only log the position
            LOGGER.warning("Invalid points message (position " + ex.getPosition() + ")");
            return null;
        }
        if (!(root instanceof JSONObject message)
                || !"reward-redeemed".equals(message.get("type"))
                || !(message.get("data") instanceof JSONObject data)
                || !(data.get("redemption") instanceof JSONObject redemption)
                || !(redemption.get("user") instanceof JSONObject user)
                || !(redemption.get("reward") instanceof JSONObject reward)) {
            return null;
        }
        String id = JSONUtil.getString(redemption, "id");
        String channelId = JSONUtil.getString(redemption, "channel_id");
        String login = JSONUtil.getString(user, "login");
        String rewardId = JSONUtil.getString(reward, "id");
        String title = JSONUtil.getString(reward, "title");
        if (StringUtil.isNullOrEmpty(id, channelId, login, rewardId, title)) {
            return null;
        }
        String displayName = JSONUtil.getString(user, "display_name");
        if (StringUtil.isNullOrEmpty(displayName)) {
            displayName = login;
        }
        String text = JSONUtil.getString(redemption, "user_input");
        if (StringUtil.isNullOrEmpty(text)) {
            // Empty instead of null, so that it still waits for the chat message
            text = JSONUtil.getBoolean(reward, "is_user_input_required", false) ? "" : null;
        }
        return new RewardRedemption(id, channelId, login, displayName, rewardId,
                title, JSONUtil.getInteger(reward, "cost", 0), text);
    }

}
