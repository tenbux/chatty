
package chatty.util.api;

import chatty.util.Debugging;
import chatty.util.JSONUtil;
import chatty.util.StringUtil;
import chatty.util.TwitchEmotesApi.EmotesetInfo;
import chatty.util.api.EmoticonUpdate.Source;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;

import java.util.HashSet;
import java.util.Set;
import java.util.logging.Logger;

/**
 *
 * @author tduva
 */
public class EmoticonParsing {
    
    private static final Logger LOGGER = Logger.getLogger(EmoticonParsing.class.getName());
    
    protected static EmoticonUpdate parseEmoteList(String json, EmoticonUpdate.Source source, String streamName, String streamId) {
        if (json == null) {
            return null;
        }
        try {
            Set<Emoticon> emotes = new HashSet<>();
            Set<String> emotesets = new HashSet<>();
            Set<EmotesetInfo> setInfos = new HashSet<>();
            
            //--------------------------
            // Parsing
            //--------------------------
            JSONParser parser = new JSONParser();
            JSONObject root = (JSONObject) parser.parse(json);
            JSONArray data = (JSONArray) root.get("data");
            for (Object o : data) {
                JSONObject entry = (JSONObject) o;
                String id = JSONUtil.getString(entry, "id");
                String code = JSONUtil.getString(entry, "name");
                String type = JSONUtil.getString(entry, "emote_type", "");
                String set = JSONUtil.getString(entry, "emote_set_id");
                String tier = JSONUtil.getString(entry, "tier");
                String owner_id = JSONUtil.getString(entry, "owner_id");
                if (owner_id == null) {
                    // Channel emotes API doesn't include owner_id
                    owner_id = streamId;
                }
                Emoticon.Builder builder = new Emoticon.Builder(Emoticon.Type.TWITCH, code);
                builder.setStringId(id);
                builder.setEmoteset(set);
                builder.setStream(streamName);
                String info;
                switch (type) {
                    case "subscriptions":
                        if (!StringUtil.isNullOrEmpty(tier)) {
                            info = "Tier "+tier.charAt(0);
                        }
                        else {
                            info = "Subemote";
                        }
                        break;
                    case "bitstier":
                        info = "Bits";
                        break;
                    case "follower":
                        info = "Follower";
                        builder.setSubType(Emoticon.SubType.FOLLOWER);
                        break;
                    default:
                        info = type;
                }
                builder.setEmotesetInfo(info);
                
                boolean add = !type.equals("smilies") || Debugging.isEnabled("smilies+");
                if (add) {
                    emotes.add(builder.build());
                    emotesets.add(set);
                    // Not all information may be available, but add anyway
                    EmotesetInfo setInfo = new EmotesetInfo(set, streamName, owner_id, info);
                    setInfos.add(setInfo);
                }
            }
            //--------------------------
            // Result
            //--------------------------
            EmoticonUpdate.Builder updateBuilder = new EmoticonUpdate.Builder(emotes);
            if (source == Source.HELIX_CHANNEL) {
                updateBuilder.setTypeToRemove(Emoticon.Type.TWITCH);
                updateBuilder.setsSetsAddedToRemove(emotesets);
                updateBuilder.setSource(source);
            }
            else {
                updateBuilder.setSetsAdded(emotesets);
                updateBuilder.setSource(source);
            }
            if (!setInfos.isEmpty()) {
                updateBuilder.setSetInfos(setInfos);
            }
            return updateBuilder.build();
        }
        catch (Exception ex) {
            LOGGER.warning("Error parsing emoticons by sets: " + ex);
        }
        return null;
    }
    
    /**
     * Emote types in the user emotes response that aren't unlocks. The other
     * types aren't listed anywhere because Twitch returns an empty type for
     * ones that aren't documented.
     */
    private static final Set<String> NOT_UNLOCKED_TYPES = Set.of(
            "subscriptions", "follower", "bitstier", "globals", "smilies");
    
    /**
     * Parse a page of the user emotes response, only returning emotes the user
     * has unlocked, so for example no subscriber or global emotes.
     * 
     * @param json
     * @return The emotes (may be empty), or null if the response is invalid
     */
    protected static Set<Emoticon> parseUnlockedEmotes(String json) {
        if (json == null) {
            return null;
        }
        try {
            Set<Emoticon> result = new HashSet<>();
            JSONObject root = (JSONObject) new JSONParser().parse(json);
            for (Object o : (JSONArray) root.get("data")) {
                JSONObject entry = (JSONObject) o;
                String id = JSONUtil.getString(entry, "id");
                String code = JSONUtil.getString(entry, "name");
                String type = JSONUtil.getString(entry, "emote_type", "");
                // Must not be null, since that would make it a global emote
                String set = JSONUtil.getString(entry, "emote_set_id", Emoticon.SET_UNKNOWN);
                if (StringUtil.isNullOrEmpty(id)
                        || StringUtil.isNullOrEmpty(code)
                        || NOT_UNLOCKED_TYPES.contains(type)
                        || Emoticon.SET_GLOBAL.equals(set)) {
                    continue;
                }
                result.add(new Emoticon.Builder(Emoticon.Type.TWITCH, code)
                        .setStringId(id)
                        .setEmoteset(set)
                        .setEmotesetInfo(type)
                        .build());
            }
            return result;
        }
        catch (Exception ex) {
            LOGGER.warning("Error parsing unlocked emotes: " + ex);
        }
        return null;
    }

}
