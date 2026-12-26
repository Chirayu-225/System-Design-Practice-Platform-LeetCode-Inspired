package dev.scaleit.jobs;

import dev.scaleit.grading.GraderProperties;
import jdk.jfr.consumer.RecordingStream;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * On Java 21 a virtual thread that waits inside "synchronized" keeps its carrier thread. With one CPU there is one
 * carrier, so a poll that waits for a database connection would stop every request, also those that hold the connections.
 */
class JobPollerPinningTest {

    @Test
    void aPollThatWaitsForTheDatabaseDoesNotHoldACarrierThread() throws Exception {
        JobQueue slow = new JobQueue(null) {
            @Override
            public List<ClaimedJob> claim(int limit, Duration lease) {
                try {
                    Thread.sleep(200); // no free connection
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return List.of();
            }
        };
        GraderProperties props = new GraderProperties("http://127.0.0.1:1", "unit-test-token-not-a-secret",
                Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(13), 2, 3,
                Duration.ofMillis(50), Duration.ofMillis(200), Duration.ofHours(1), Duration.ofSeconds(1));
        JobPoller poller = new JobPoller(slow, null, props, Duration.ofSeconds(1));

        Queue<String> pinned = new ConcurrentLinkedQueue<>();
        try (RecordingStream events = new RecordingStream()) {
            events.enable("jdk.VirtualThreadPinned").withThreshold(Duration.ofMillis(20)).withStackTrace();
            events.onEvent("jdk.VirtualThreadPinned", e -> pinned.add(String.valueOf(e.getStackTrace())));
            events.startAsync();
            Thread.ofVirtual().start(poller::poll).join();
            events.stop(); // waits until every event has been delivered
        }
        assertTrue(pinned.stream().noneMatch(stack -> stack.contains("JobPoller")), () -> "pinned: " + pinned);
    }
}
