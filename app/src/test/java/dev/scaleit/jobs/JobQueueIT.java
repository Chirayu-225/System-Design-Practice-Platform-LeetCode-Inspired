package dev.scaleit.jobs;

import dev.scaleit.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** The Postgres job queue, exercised with real concurrent transactions. */
class JobQueueIT extends IntegrationTestBase {

    @Autowired
    JobQueue queue;

    private long newJob() {
        long attemptId = newAttempt().getId();
        queue.enqueue(attemptId, JobKind.GRADE, 3);
        return attemptId;
    }

    @Test
    void enqueueIsIdempotent() {
        long attemptId = newJob();
        queue.enqueue(attemptId, JobKind.GRADE, 3);
        assertEquals(1L, (long) jdbc.queryForObject("SELECT count(*) FROM grading_job WHERE attempt_id = ?", Long.class, attemptId));
    }

    @Test
    void concurrentWorkersNeverClaimTheSameJob() throws Exception {
        int jobs = 40;
        int workers = 8;
        for (int i = 0; i < jobs; i++) {
            newJob();
        }
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        CountDownLatch start = new CountDownLatch(1);
        ConcurrentLinkedQueue<Long> claimed = new ConcurrentLinkedQueue<>();
        List<Future<?>> futures = new ArrayList<>();
        for (int w = 0; w < workers; w++) {
            futures.add(pool.submit(() -> {
                start.await();
                while (true) {
                    List<ClaimedJob> got = queue.claim(3, Duration.ofMinutes(5));
                    if (got.isEmpty()) {
                        return null;
                    }
                    got.forEach(j -> claimed.add(j.id()));
                }
            }));
        }
        start.countDown(); // all workers race for the same rows at once
        for (Future<?> f : futures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertEquals(jobs, claimed.size(), "every job claimed");
        assertEquals(jobs, new HashSet<>(claimed).size(), "no job claimed twice (FOR UPDATE SKIP LOCKED)");
        assertEquals((long) jobs, (long) jdbc.queryForObject(
                "SELECT count(*) FROM grading_job WHERE status = 'RUNNING' AND tries = 1", Long.class));
    }

    @Test
    void activeLeaseIsNotReclaimed() {
        newJob();
        assertEquals(1, queue.claim(5, Duration.ofMinutes(5)).size());
        assertTrue(queue.claim(5, Duration.ofMinutes(5)).isEmpty());
    }

    @Test
    void expiredLeaseIsReclaimedAndTheOldOwnerIsFencedOut() throws Exception {
        newJob();
        ClaimedJob crashed = queue.claim(1, Duration.ofMillis(1)).get(0); // a worker that died mid-job
        Thread.sleep(50);

        ClaimedJob reclaimed = queue.claim(1, Duration.ofMinutes(5)).get(0);
        assertEquals(crashed.id(), reclaimed.id());
        assertEquals(2, reclaimed.tries(), "a reclaim counts as a try");
        assertNotEquals(crashed.leaseToken(), reclaimed.leaseToken());

        // The old owner wakes up: every write it attempts is rejected by the fencing token.
        assertFalse(queue.complete(crashed));
        assertFalse(queue.retryLater(crashed, Duration.ZERO, "late"));
        assertFalse(queue.kill(crashed, "late"));

        assertTrue(queue.complete(reclaimed));
        assertEquals("DONE", jobStatus(reclaimed.id()));
    }

    @Test
    void retryLaterWaitsUntilNextRunAt() {
        newJob();
        ClaimedJob job = queue.claim(1, Duration.ofMinutes(5)).get(0);
        assertTrue(queue.retryLater(job, Duration.ofHours(1), "groq returned 503"));
        assertTrue(queue.claim(1, Duration.ofMinutes(5)).isEmpty(), "not due yet");
        assertEquals("groq returned 503",
                jdbc.queryForObject("SELECT last_error FROM grading_job WHERE id = ?", String.class, job.id()));

        jdbc.update("UPDATE grading_job SET next_run_at = now() WHERE id = ?", job.id());
        assertEquals(2, queue.claim(1, Duration.ofMinutes(5)).get(0).tries());
    }

    @Test
    void deadJobIsNeverClaimedAgain() {
        newJob();
        ClaimedJob job = queue.claim(1, Duration.ofMinutes(5)).get(0);
        assertTrue(queue.kill(job, "PROVIDER_CONFIG: bad key"));
        assertTrue(queue.claim(1, Duration.ofMinutes(5)).isEmpty());
        assertEquals(1, queue.countDead());
        assertEquals(0, queue.countOpen());
    }
}
