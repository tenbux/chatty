package chatty.util.api.pointsfeed;

import chatty.util.api.pointsfeed.PointsFeed.Topic;
import java.util.Set;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class FeedTopicsTest {

    @Test
    public void test_getEnabledTopics_allOff_enablesNothing() {
        assertEquals(Set.of(), PointsFeed.getEnabledTopics(false, false, false, false));
    }

    @Test
    public void test_getEnabledTopics_nextAdAlone_enablesOnlyAds() {
        assertEquals(Set.of(Topic.ADS), PointsFeed.getEnabledTopics(false, false, false, true));
    }

    @Test
    public void test_getEnabledTopics_withoutNextAd_followsOlderSettings() {
        assertEquals(Set.of(Topic.REDEEMS), PointsFeed.getEnabledTopics(true, false, false, false));
        assertEquals(Set.of(Topic.ADS), PointsFeed.getEnabledTopics(false, true, false, false));
        assertEquals(Set.of(Topic.ADS), PointsFeed.getEnabledTopics(false, false, true, false));
        assertEquals(Set.of(Topic.REDEEMS, Topic.ADS), PointsFeed.getEnabledTopics(true, true, true, false));
    }

}
