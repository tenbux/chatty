package chatty;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Channels are often joined within the delay of the EventSub check, and a
 * channel whose check is lost gets no AutoMod or moderation events.
 */
public class TwitchClientEventSubCheckTest {

    @Test
    public void test_queueEventSubCheck_differentStreams_allRun() throws InterruptedException {
        Object owner = new Object();
        CountDownLatch checks = new CountDownLatch(2);

        TwitchClient.queueEventSubCheck(owner, "stream1", checks::countDown);
        TwitchClient.queueEventSubCheck(owner, "stream2", checks::countDown);

        assertTrue("A check was dropped", checks.await(2, TimeUnit.SECONDS));
    }

    @Test
    public void test_queueEventSubCheck_sameStream_onlyLatestRuns() throws InterruptedException {
        Object owner = new Object();
        List<String> checks = new CopyOnWriteArrayList<>();
        CountDownLatch laterCheck = new CountDownLatch(1);

        TwitchClient.queueEventSubCheck(owner, "stream1", () -> checks.add("first"));
        TwitchClient.queueEventSubCheck(owner, "stream1", () -> checks.add("latest"));
        // Runs after the ones above, since they share one timer thread
        TwitchClient.queueEventSubCheck(new Object(), "stream1", laterCheck::countDown);

        assertTrue(laterCheck.await(2, TimeUnit.SECONDS));
        assertEquals(List.of("latest"), checks);
    }

}
