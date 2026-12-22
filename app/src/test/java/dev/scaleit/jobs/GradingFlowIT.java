package dev.scaleit.jobs;

import dev.scaleit.IntegrationTestBase;
import dev.scaleit.domain.Attempt;
import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.GradeResult.DimensionScore;
import dev.scaleit.domain.ImprovementStatus;
import dev.scaleit.grading.GradeRequest;
import dev.scaleit.grading.GraderException;
import dev.scaleit.grading.GraderResponses;
import dev.scaleit.grading.GradingService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * The whole grading path: submit -> durable job -> worker -> (fake) grader -> validated, weighted
 * score saved -> improvement job. Failures, retries, dead-lettering and a lost-update race included.
 */
class GradingFlowIT extends IntegrationTestBase {

    @Autowired
    GradingService grading;
    @Autowired
    JobPoller poller;
    @Autowired
    JobRunner runner;
    @Autowired
    JobQueue queue;

    private static final GraderResponses.Improve IMPROVEMENT = new GraderResponses.Improve(
            "STAFF_ADDITIONS", "Split Book into Book and BookCopy.", "fake/model", "v-test",
            new GraderResponses.Usage(10, 20, 1));

    /** Scores in Dimension order: requirements, architecture, data_model, scalability, tradeoffs, reliability_security. */
    private static GraderResponses.Grade grade(int... scores) {
        List<DimensionScore> dims = new ArrayList<>();
        Dimension[] all = Dimension.values();
        for (int i = 0; i < scores.length; i++) {
            dims.add(new DimensionScore(all[i].key(), scores[i], "comment"));
        }
        return new GraderResponses.Grade(dims, List.of("strength"), List.of("gap"), "fake/model", "v-test",
                new GraderResponses.Usage(100, 50, 1));
    }

    /** Same numbers as the real Groq end-to-end run on 2026-11-24: 41 / 13 = 3.15 -> 3.2 with library weights. */
    private static final int[] LIBRARY_SCORES = {3, 2, 4, 2, 3, 2};

    /** Runs the poller until the attempt reaches the state we want (tests own the polling; see application-it.yml). */
    private Attempt await(long attemptId, Predicate<Attempt> done) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000;
        while (true) {
            poller.poll();
            Attempt a = attempts.findById(attemptId).orElseThrow();
            if (done.test(a)) {
                return a;
            }
            if (System.currentTimeMillis() > deadline) {
                fail("attempt " + attemptId + " stuck in " + a.getStatus() + " / " + a.getImprovementStatus()
                        + "; jobs: " + jdbc.queryForList("SELECT kind, status, tries, last_error FROM grading_job"));
            }
            Thread.sleep(50);
        }
    }

    private Map<String, Object> job(long attemptId, JobKind kind) {
        return jdbc.queryForMap("SELECT id, status, tries, last_error FROM grading_job WHERE attempt_id = ? AND kind = ?",
                attemptId, kind.name());
    }

    private int tries(long attemptId, JobKind kind) {
        return ((Number) job(attemptId, kind).get("tries")).intValue();
    }

    private static boolean finished(Attempt a) {
        return a.isFailed() || (a.isGraded() && !a.isImprovementPending());
    }

    @Test
    void submitGradesWithTheWeightedScoreAndThenImproves() throws Exception {
        when(grader.grade(any(), anyString())).thenReturn(grade(LIBRARY_SCORES));
        when(grader.improve(any(), anyString())).thenReturn(IMPROVEMENT);

        Attempt submitted = grading.submit(problem(LIBRARY), ANSWER, UUID.randomUUID());
        Attempt done = await(submitted.getId(), GradingFlowIT::finished);

        assertTrue(done.isGraded());
        assertEquals(0, new BigDecimal("3.2").compareTo(done.getOverallScore()), "weighted, not the plain mean 2.7");
        assertEquals(ImprovementStatus.DONE, done.getImprovementStatus());
        assertEquals(6L, (long) jdbc.queryForObject("SELECT count(*) FROM attempt_dimension_score WHERE attempt_id = ?",
                Long.class, done.getId()));
        assertEquals("DONE", job(done.getId(), JobKind.GRADE).get("status"));
        assertEquals("DONE", job(done.getId(), JobKind.IMPROVE).get("status"));

        ArgumentCaptor<GradeRequest> request = ArgumentCaptor.forClass(GradeRequest.class);
        ArgumentCaptor<String> requestId = ArgumentCaptor.forClass(String.class);
        verify(grader, times(1)).grade(request.capture(), requestId.capture());
        assertEquals(Integer.valueOf(5), request.getValue().rubric().weights().get("data_model"), "weights sent to the grader");
        assertTrue(requestId.getValue().matches("attempt-" + done.getId() + "-job-\\d+-try-1"), requestId.getValue());
    }

    @Test
    void retryableFailureIsRetriedThenSucceeds() throws Exception {
        when(grader.grade(any(), anyString()))
                .thenThrow(new GraderException("UPSTREAM_UNAVAILABLE", true, "groq returned 503"))
                .thenReturn(grade(LIBRARY_SCORES));
        when(grader.improve(any(), anyString())).thenReturn(IMPROVEMENT);

        Attempt done = await(grading.submit(problem(LIBRARY), ANSWER, UUID.randomUUID()).getId(), GradingFlowIT::finished);

        assertTrue(done.isGraded());
        assertEquals(2, tries(done.getId(), JobKind.GRADE));
        verify(grader, times(2)).grade(any(), anyString());
    }

    /**
     * A free host sleeps the grader and needs about a minute to wake it. Meanwhile calls fail at once, so the
     * scheduled waits alone must span that minute before the tries run out. The test reads each wait from the
     * job row and then skips it, so it doesn't have to sit through them.
     */
    @Test
    void aGradingSentWhileTheGraderIsWakingUpSucceeds() throws Exception {
        String[] wakingUp = {"GRADER_HTTP_502", "GRADER_UNREACHABLE"};
        when(grader.grade(any(), anyString()))
                .thenThrow(new GraderException(wakingUp[0], true, "bad gateway"))
                .thenThrow(new GraderException(wakingUp[1], true, "connection refused"))
                .thenReturn(grade(LIBRARY_SCORES));
        when(grader.improve(any(), anyString())).thenReturn(IMPROVEMENT);
        long id = grading.submit(problem(LIBRARY), ANSWER, UUID.randomUUID()).getId();

        for (int failure = 1; failure <= wakingUp.length; failure++) {
            int expectedTries = failure;
            await(id, a -> "QUEUED".equals(job(id, JobKind.GRADE).get("status")) && tries(id, JobKind.GRADE) == expectedTries);
            double wait = jdbc.queryForObject("SELECT extract(epoch FROM next_run_at - now()) FROM grading_job "
                    + "WHERE attempt_id = ? AND kind = 'GRADE'", Double.class, id);
            // Production has 5 tries, so 4 waits of at least 20s: over 60s even if every call fails instantly.
            assertTrue(wait > 18, "retry " + failure + " scheduled after only " + wait + "s");
            jdbc.update("UPDATE grading_job SET next_run_at = now() WHERE attempt_id = ? AND kind = 'GRADE'", id);
        }

        Attempt done = await(id, GradingFlowIT::finished);
        assertTrue(done.isGraded());
        assertEquals(3, tries(id, JobKind.GRADE));
    }

    @Test
    void invalidModelOutputIsRetried() throws Exception {
        when(grader.grade(any(), anyString()))
                .thenReturn(grade(5, 5, 5, 5, 5)) // only five dimensions: GradeValidator rejects it
                .thenReturn(grade(LIBRARY_SCORES));
        when(grader.improve(any(), anyString())).thenReturn(IMPROVEMENT);

        Attempt done = await(grading.submit(problem(LIBRARY), ANSWER, UUID.randomUUID()).getId(), GradingFlowIT::finished);

        assertTrue(done.isGraded());
        assertEquals(2, tries(done.getId(), JobKind.GRADE));
    }

    @Test
    void nonRetryableFailureIsDeadLetteredAtOnce() throws Exception {
        when(grader.grade(any(), anyString()))
                .thenThrow(new GraderException("PROVIDER_CONFIG", false, "groq rejected the request (401)"));

        Attempt done = await(grading.submit(problem(LIBRARY), ANSWER, UUID.randomUUID()).getId(), GradingFlowIT::finished);

        assertTrue(done.isFailed());
        assertEquals("PROVIDER_CONFIG", done.getErrorCode());
        Map<String, Object> job = job(done.getId(), JobKind.GRADE);
        assertEquals("DEAD", job.get("status"));
        assertEquals(1, ((Number) job.get("tries")).intValue());
        verify(grader, times(1)).grade(any(), anyString());
    }

    @Test
    void retriesStopAtMaxTries() throws Exception {
        when(grader.grade(any(), anyString()))
                .thenThrow(new GraderException("UPSTREAM_UNAVAILABLE", true, "groq returned 503"));

        Attempt done = await(grading.submit(problem(LIBRARY), ANSWER, UUID.randomUUID()).getId(), GradingFlowIT::finished);

        assertTrue(done.isFailed());
        assertEquals("DEAD", job(done.getId(), JobKind.GRADE).get("status"));
        verify(grader, times(3)).grade(any(), anyString()); // grader.max-tries in application-it.yml
    }

    @Test
    void replayedSubmissionReturnsTheSameAttemptAndOneJob() throws Exception {
        when(grader.grade(any(), anyString())).thenReturn(grade(LIBRARY_SCORES));
        when(grader.improve(any(), anyString())).thenReturn(IMPROVEMENT);
        UUID key = UUID.randomUUID();

        Attempt first = grading.submit(problem(LIBRARY), ANSWER, key);
        Attempt replay = grading.submit(problem(LIBRARY), ANSWER, key);
        assertEquals(first.getId(), replay.getId());
        assertThrows(GradingService.IdempotencyConflictException.class,
                () -> grading.submit(problem(LIBRARY), ANSWER + " (edited)", key));

        await(first.getId(), GradingFlowIT::finished);
        assertEquals(1, attempts.count());
        verify(grader, times(1)).grade(any(), anyString());
    }

    @Test
    void jobOfACrashedWorkerIsPickedUpAfterItsLeaseExpires() throws Exception {
        when(grader.grade(any(), anyString())).thenReturn(grade(LIBRARY_SCORES));
        when(grader.improve(any(), anyString())).thenReturn(IMPROVEMENT);
        long attemptId = newAttempt().getId();
        queue.enqueue(attemptId, JobKind.GRADE, 3);
        ClaimedJob crashed = queue.claim(1, java.time.Duration.ofMillis(1)).get(0); // claimed, then the worker died
        Thread.sleep(50);

        Attempt done = await(attemptId, GradingFlowIT::finished);

        assertTrue(done.isGraded());
        assertEquals(2, tries(attemptId, JobKind.GRADE));
        assertFalse(queue.complete(crashed), "the crashed worker can't complete a job it no longer owns");
    }

    /**
     * The lost-update race the design exists to prevent. Worker A is stuck in a slow grader call
     * when its lease expires; worker B reclaims the job and saves its grade. When A's call finally
     * returns, A's grade must be thrown away, not written over B's.
     */
    @Test
    void slowWorkerWhoseLeaseExpiredCannotOverwriteTheNewOwner() throws Exception {
        CountDownLatch aInsideGrader = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        when(grader.grade(any(), anyString())).thenAnswer(inv -> {
            String requestId = inv.getArgument(1);
            if (requestId.endsWith("-try-1")) {          // worker A
                aInsideGrader.countDown();
                assertTrue(releaseA.await(10, TimeUnit.SECONDS));
                return grade(9, 9, 9, 9, 9, 9);
            }
            return grade(LIBRARY_SCORES);                // worker B
        });
        when(grader.improve(any(), anyString())).thenReturn(IMPROVEMENT);

        long attemptId = newAttempt().getId();
        queue.enqueue(attemptId, JobKind.GRADE, 3);
        ClaimedJob a = queue.claim(1, java.time.Duration.ofMillis(1)).get(0);
        Thread workerA = Thread.ofVirtual().start(() -> runner.run(a));
        assertTrue(aInsideGrader.await(10, TimeUnit.SECONDS));
        Thread.sleep(50); // A's lease is now expired while it waits on the grader

        Attempt graded = await(attemptId, Attempt::isGraded); // worker B reclaims and grades
        assertEquals(0, new BigDecimal("3.2").compareTo(graded.getOverallScore()));

        releaseA.countDown();
        workerA.join(10_000);
        assertFalse(workerA.isAlive());

        Attempt after = attempts.findById(attemptId).orElseThrow();
        assertEquals(0, new BigDecimal("3.2").compareTo(after.getOverallScore()), "A's 9.0 must be discarded");
        assertEquals(6L, (long) jdbc.queryForObject(
                "SELECT count(*) FROM attempt_dimension_score WHERE attempt_id = ? AND score <> 9", Long.class, attemptId));
        await(attemptId, GradingFlowIT::finished);
    }
}
