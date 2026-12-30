
package chatty.util.modview;

import chatty.util.JSONUtil;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.json.simple.JSONArray;
import org.json.simple.JSONObject;
import org.json.simple.parser.JSONParser;
import org.json.simple.parser.ParseException;

/**
 * A message from the browser extension.
 *
 * @param type What the message is about
 * @param channel The channel of the mod view tab, or null if the type has none
 * @param page When the page in the tab was loaded, which tells page loads apart
 * @param access Whether the user may see the ad schedule, or null if unknown
 * @param loaded The schedule from when the page was loaded, or null
 * @param update The last schedule update the page received, or null
 * @param alert Twitch's alert for the upcoming ad, or null if none is shown
 * @param code The pairing code, only for HELLO
 * @param request The number of the snooze request, only for SNOOZE
 * @param result What became of the snooze request, only for SNOOZE
 */
public record ModViewMessage(Type type, String channel, long page, Boolean access,
        AdSchedule loaded, AdSchedule update, AdAlert alert,
        String code, int request, SnoozeResult result) {

    public enum Type { HELLO, TAB, CLOSED, PING, SNOOZE }

    public enum SnoozeResult {
        /** The button was pressed, which doesn't mean yet that it worked. */
        PRESSED,
        /** The button was certainly not pressed. */
        UNAVAILABLE,
        /** The tab didn't answer. */
        UNKNOWN
    }

    private static final int VERSION = 1;
    private static final int MAX_ALERT_ID_LENGTH = 100;
    private static final Pattern CHANNEL = Pattern.compile("[a-z0-9_]{1,25}");

    /**
     * @return The same message as if no alert was shown
     */
    public ModViewMessage withoutAlert() {
        return new ModViewMessage(type, channel, page, access, loaded, update, null, code, request, result);
    }

    /**
     * @param json The text of the message
     * @return The message, or null if it is invalid
     */
    public static ModViewMessage decode(String json) {
        if (json == null) {
            return null;
        }
        Object root;
        try {
            root = new JSONParser().parse(json);
        }
        catch (ParseException ex) {
            return null;
        }
        if (!(root instanceof JSONObject data) || !(data.get("type") instanceof String type)) {
            return null;
        }
        String channel = JSONUtil.getString(data, "channel");
        return switch (type) {
            case "hello" -> decodeHello(data);
            case "ping" -> new ModViewMessage(Type.PING, null, 0, null, null, null, null, null, 0, null);
            case "closed" -> isValidChannel(channel)
                    ? new ModViewMessage(Type.CLOSED, channel, 0, null, null, null, null, null, 0, null)
                    : null;
            case "tab" -> isValidChannel(channel) && data.get("page") instanceof Number page
                    ? new ModViewMessage(Type.TAB, channel, page.longValue(),
                            data.get("access") instanceof Boolean access ? access : null,
                            decodeSchedule(data.get("loaded")),
                            decodeSchedule(data.get("update")),
                            decodeAlert(data.get("alert")),
                            null, 0, null)
                    : null;
            case "snooze" -> isValidChannel(channel) ? decodeSnooze(data, channel) : null;
            default -> null;
        };
    }

    static boolean isValidChannel(String channel) {
        return channel != null && CHANNEL.matcher(channel).matches();
    }

    private static ModViewMessage decodeHello(JSONObject data) {
        String code = JSONUtil.getString(data, "code");
        if (code == null || JSONUtil.getInteger(data, "version", 0) != VERSION) {
            return null;
        }
        return new ModViewMessage(Type.HELLO, null, 0, null, null, null, null, code, 0, null);
    }

    private static ModViewMessage decodeSnooze(JSONObject data, String channel) {
        SnoozeResult result = switch (JSONUtil.getString(data, "result", "")) {
            case "pressed" -> SnoozeResult.PRESSED;
            case "unavailable" -> SnoozeResult.UNAVAILABLE;
            case "unknown" -> SnoozeResult.UNKNOWN;
            default -> null;
        };
        if (result == null || !(data.get("request") instanceof Number request)) {
            return null;
        }
        return new ModViewMessage(Type.SNOOZE, channel, 0, null, null, null, null, null, request.intValue(), result);
    }

    private static AdAlert decodeAlert(Object value) {
        if (!(value instanceof JSONObject data)) {
            return null;
        }
        String id = JSONUtil.getString(data, "id");
        if (id == null || id.isEmpty() || id.length() > MAX_ALERT_ID_LENGTH) {
            return null;
        }
        return new AdAlert(id, getCount(data, "left"), getCount(data, "max"),
                Boolean.TRUE.equals(data.get("enabled")));
    }

    private static AdSchedule decodeSchedule(Object value) {
        if (!(value instanceof JSONObject data)) {
            return null;
        }
        JSONObject snooze = data.get("snooze") instanceof JSONObject object ? object : new JSONObject();
        return new AdSchedule(
                JSONUtil.getString(data, "kind"),
                decodeAds(data.get("ads")),
                getCount(snooze, "left"),
                getCount(snooze, "max"),
                parseTime(snooze.get("nextAt")));
    }

    /**
     * @return The ads, or null if any can't be read, because leaving one out
     * would look as if it wasn't planned
     */
    private static List<AdSchedule.Ad> decodeAds(Object value) {
        if (!(value instanceof JSONArray items)) {
            return null;
        }
        List<AdSchedule.Ad> result = new ArrayList<>();
        for (Object item : items) {
            Instant at = item instanceof JSONObject ad ? parseTime(ad.get("at")) : null;
            if (at == null) {
                return null;
            }
            result.add(new AdSchedule.Ad(at,
                    Math.max(0, JSONUtil.getInteger((JSONObject) item, "seconds", 0))));
        }
        return List.copyOf(result);
    }

    private static Integer getCount(JSONObject data, String key) {
        int count = JSONUtil.getInteger(data, key, -1);
        return count < 0 ? null : count;
    }

    private static Instant parseTime(Object value) {
        if (!(value instanceof String text)) {
            return null;
        }
        try {
            return Instant.parse(text);
        }
        catch (DateTimeParseException ex) {
            return null;
        }
    }

    // The code must not end up in a log
    @Override
    public String toString() {
        return String.format("%s[%s page:%d access:%s loaded:%s update:%s alert:%s request:%d result:%s]",
                type, channel, page, access, loaded, update, alert, request, result);
    }

}
