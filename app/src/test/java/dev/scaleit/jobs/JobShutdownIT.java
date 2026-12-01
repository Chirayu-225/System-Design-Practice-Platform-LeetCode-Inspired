package dev.scaleit.jobs;

import dev.scaleit.IntegrationTestBase;
import dev.scaleit.domain.Attempt;
import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.GradeResult.DimensionScore;
import dev.scaleit.grading.GraderProperties;
import dev.scaleit.grading.GraderResponses;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * What happens to a job when the app that claimed it stops: a graceful shutdown (SIGTERM) and a crash.
 * Each test builds its own JobPoller instances, standing in for separate app instances sharing one
 * Postgres, and asserts the attempt is graded exactly once with one set of scores.
 */
class JobShutdownIT extends IntegrationTestBase {

    @Autowired
    JobQueue queue;
    @Autowired
    JobRunner runner;
    @Autowired
    GraderProperties props;

    private static final GraderResponses.Improve IMPROVEMENT = new GraderResponses.Improve(
            "STAFF_ADDITIONS", "Split Book into Book and BookCopy.", "fake/model", "v-test",
            new GraderResponses.Usage(10, 20, 1));

    private static GraderResponses.Grade grade(int... scores) {
        List<DimensionScore> dims = new ArrayList<>();
        Dimension[] all = Dimension.values();
        for (int i = 0; i < scores.length; i++) {
            dims.add(new DimensionScore(all[i].key(), scores[i], "comment"));
        }
        return new GraderResponses.Grade(dims, List.of("strength"), List.of("gap"), "fake/model", "v-test",
                new GraderResponses.Usage(100, 50, 1));
    }

    /** Weighted with the library problem's weights: 3.2 (same numbers as GradingFlowIT). */
    private static final int[] LIBRARY_SCORES = {3, 2, 4, 2, 3, 2};

    private JobPoller poller(Duration grace) {
        return new JobPoller(queue, runner, props, grace);
    }

    private long queuedAttempt() {
        long attemptId = newAttempt().getId();
        queue.enqueue(attemptId, JobKind.GRADE, 3);
        return attemptId;
    }

    private Map<String, Object> gradeJob(long attemptId) {
        return jdbc.queryForMap("SELECT status, tries, lease_token FROM grading_job WHERE attempt_id = ? AND kind = 'GRADE'",
                attemptId);
    }

    private Attempt await(JobPoller poller, long attemptId, Predicate<Attempt> done) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (true) {
            poller.poll();
            Attempt a = attempts.findById(attemptId).orElseThrow();
            if (done.test(a)) {
                return a;
            }
            assertTrue(System.currentTimeMillis() < deadline, "attempt stuck in " + a.getStatus() + ": "
                    + jdbc.queryForList("SELECT kind, status, tries FROM grading_job"));
            Thread.sleep(50);
        }
    }

    private void assertGradedOnce(long attemptId) {
        Attempt a = attempts.findById(attemptId).orElseThrow();
        assertTrue(a.isGraded());
        assertEquals(0, new BigDecimal("3.2").compareTo(a.getOverallScore()), "the winning grade, not the stale one");
        assertEquals(6L, (long) jdbc.queryForObject("SELECT count(*) FROM attempt_dimension_score WHERE attempt_id = ?",
                Long.class, attemptId), "one set of dimension scores");
        assertEquals(1L, (long) jdbc.queryForObject(
                "SELECT count(*) FROM grading_job WHERE attempt_id = ? AND kind = 'GRADE'", Long.class, attemptId));
        assertEquals("DONE", gradeJob(attemptId).get("status"));
    }

    @Test
    void gracefulShutdownLetsTheRunningJobFinishAndClaimsNothingNew() throws Exception {
        CountDownLatch inGrader = new CountDownLatch(1);
        CountDownLatch finishGrading = new CountDownLatch(1);
        when(grader.grade(any(), anyString())).thenAnswer(inv -> {
            inGrader.countDown();
            assertTrue(finishGrading.await(10, TimeUnit.SECONDS));
            return grade(LIBRARY_SCORES);
        });
        when(grader.improve(any(), anyString())).thenReturn(IMPROVEMENT);
        JobPoller app = poller(Duration.ofSeconds(10));
        long attemptId = queuedAttempt();

        app.poll();
        assertTrue(inGrader.await(10, TimeUnit.SECONDS));
        Thread sigterm = Thread.ofVirtual().start(() -> {
            try {
                app.shutdown();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Thread.sleep(200);
        assertTrue(sigterm.isAlive(), "shutdown waits for the in-flight job");

        long late = queuedAttempt();
        app.poll();
        assertEquals("QUEUED", gradeJob(late).get("status"), "a stopping app claims no new work");

        finishGrading.countDown();
        sigterm.join(10_000);
        assertFalse(sigterm.isAlive());

        assertGradedOnce(attemptId);
        assertEquals(1, ((Number) gradeJob(attemptId).get("tries")).intValue());
        verify(grader, times(1)).grade(any(), anyString());
    }

    @Test
    void jobThatOutlivesTheGracePeriodIsReleasedAndGradedOnceByTheNextInstance() throws Exception {
        CountDownLatch inGrader = new CountDownLatch(1);
        CountDownLatch stuckForever = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(grader.grade(any(), anyString())).thenAnswer(inv -> {
            if (calls.incrementAndGet() == 1) { // the first instance: stuck in a slow call, ignores interrupts
                inGrader.countDown();
                while (true) {
                    try {
                        if (stuckForever.await(10, TimeUnit.SECONDS)) {
                            break;
                        }
                    } catch (InterruptedException ignored) {
                        // a slow provider call doesn't care that the app is stopping
                    }
                }
                return grade(9, 9, 9, 9, 9, 9);
            }
            return grade(LIBRARY_SCORES);
        });
        when(grader.improve(any(), anyString())).thenReturn(IMPROVEMENT);
        JobPoller first = poller(Duration.ofMillis(300));
        JobPoller second = poller(Duration.ofSeconds(10));
        long attemptId = queuedAttempt();

        first.poll();
        assertTrue(inGrader.await(10, TimeUnit.SECONDS));
        assertEquals("RUNNING", gradeJob(attemptId).get("status"));
        first.shutdown(); // SIGTERM; the grace period passes with the job still running

        Map<String, Object> released = gradeJob(attemptId);
        assertEquals("QUEUED", released.get("status"), "released, not left RUNNING until the 13s lease expires");
        assertNull(released.get("lease_token"));
        assertEquals(0, ((Number) released.get("tries")).intValue(), "the try is refunded");

        await(second, attemptId, Attempt::isGraded); // the next start picks it up at once
        stuckForever.countDown();                     // the stuck worker finally returns its stale 9.0 grade
        Thread.sleep(500);

        assertGradedOnce(attemptId);
        verify(grader, times(2)).grade(any(), anyString());
        second.shutdown();
    }

    @Test
    void jobOfAKilledAppIsGradedOnceAfterItsLeaseExpires() throws Exception {
        CountDownLatch inGrader = new CountDownLatch(1);
        CountDownLatch zombieResumes = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(grader.grade(any(), anyString())).thenAnswer(inv -> {
            if (calls.incrementAndGet() == 1) { // the app that is about to be killed
                inGrader.countDown();
                assertTrue(zombieResumes.await(10, TimeUnit.SECONDS));
                return grade(9, 9, 9, 9, 9, 9);
            }
            return grade(LIBRARY_SCORES);
        });
        when(grader.improve(any(), anyString())).thenReturn(IMPROVEMENT);
        JobPoller doomed = poller(Duration.ofSeconds(10));
        JobPoller restarted = poller(Duration.ofSeconds(10));
        long attemptId = queuedAttempt();

        doomed.poll();
        assertTrue(inGrader.await(10, TimeUnit.SECONDS));
        // kill -9 releases nothing: the job stays RUNNING, and nobody else may take it while the lease is live.
        restarted.poll();
        assertEquals(1, calls.get(), "an active lease is not reclaimed");
        jdbc.update("UPDATE grading_job SET locked_until = now() - interval '1 second' WHERE attempt_id = ?", attemptId);

        await(restarted, attemptId, Attempt::isGraded);
        zombieResumes.countDown(); // the "dead" process's thread wakes up once more: it must be fenced out
        Thread.sleep(500);

        assertGradedOnce(attemptId);
        assertEquals(2, ((Number) gradeJob(attemptId).get("tries")).intValue(), "a crash costs a try");
    }
}
