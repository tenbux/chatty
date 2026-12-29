
package chatty.util.api.pointsfeed;

import org.json.simple.JSONObject;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class RewardRedemptionTest {

    @Test
    public void test_decode_withoutText_textIsNull() {
        RewardRedemption result = RewardRedemption.decode(message("reward-redeemed", redemption()));

        assertEquals(new RewardRedemption("r1", "100", "someuser", "SomeUser", "w1", "Login", 5, null), result);
    }

    @Test
    public void test_decode_withText_hasText() {
        JSONObject redemption = redemption();
        put(redemption, "user_input", "hello");

        assertEquals("hello", RewardRedemption.decode(message("reward-redeemed", redemption)).text());
    }

    @Test
    public void test_decode_requiredTextMissing_textIsEmpty() {
        JSONObject redemption = redemption();
        put(child(redemption, "reward"), "is_user_input_required", true);

        assertEquals("", RewardRedemption.decode(message("reward-redeemed", redemption)).text());
    }

    @Test
    public void test_decode_emptyTextNotRequired_textIsNull() {
        JSONObject redemption = redemption();
        put(redemption, "user_input", "");

        RewardRedemption result = RewardRedemption.decode(message("reward-redeemed", redemption));

        assertNotNull(result);
        assertNull(result.text());
    }

    @Test
    public void test_decode_missingDisplayName_usesLogin() {
        JSONObject redemption = redemption();
        child(redemption, "user").remove("display_name");

        assertEquals("someuser", RewardRedemption.decode(message("reward-redeemed", redemption)).displayName());
    }

    @Test
    public void test_decode_otherType_returnsNull() {
        assertNull(RewardRedemption.decode(message("automatic-reward-redeemed", redemption())));
        assertNull(RewardRedemption.decode(message("custom-reward-updated", redemption())));
    }

    @Test
    public void test_decode_invalid_returnsNull() {
        assertNull(RewardRedemption.decode(null));
        assertNull(RewardRedemption.decode("not json"));
        assertNull(RewardRedemption.decode("[]"));
        assertNull(RewardRedemption.decode("{}"));
        assertNull(RewardRedemption.decode("{\"type\":\"reward-redeemed\",\"data\":[]}"));
    }

    @Test
    public void test_decode_missingRequiredField_returnsNull() {
        String[][] paths = {{"id"}, {"channel_id"}, {"user"}, {"reward"},
            {"user", "login"}, {"reward", "id"}, {"reward", "title"}};
        for (String[] path : paths) {
            JSONObject redemption = redemption();
            JSONObject parent = path.length == 1 ? redemption : child(redemption, path[0]);
            parent.remove(path[path.length - 1]);

            assertNull(String.join(".", path),
                    RewardRedemption.decode(message("reward-redeemed", redemption)));
        }
    }

    private static JSONObject redemption() {
        JSONObject user = object("id", "200", "login", "someuser", "display_name", "SomeUser");
        JSONObject reward = object("id", "w1", "title", "Login", "cost", 5, "is_user_input_required", false);
        return object("id", "r1", "channel_id", "100", "user", user, "reward", reward);
    }

    private static String message(String type, JSONObject redemption) {
        return object("type", type, "data", object("redemption", redemption)).toJSONString();
    }

    private static JSONObject child(JSONObject parent, String key) {
        return (JSONObject) parent.get(key);
    }

    @SuppressWarnings("unchecked")
    private static void put(JSONObject target, String key, Object value) {
        target.put(key, value);
    }

    private static JSONObject object(Object... keysAndValues) {
        Map<Object, Object> values = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            values.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return new JSONObject(values);
    }

}
