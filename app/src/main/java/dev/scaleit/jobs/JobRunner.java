package dev.scaleit.jobs;

import dev.scaleit.domain.Attempt;
import dev.scaleit.domain.GradeResult;
import dev.scaleit.domain.Improvement;
import dev.scaleit.grading.GradeRequest;
import dev.scaleit.grading.GradeValidator;
import dev.scaleit.grading.GraderClient;
import dev.scaleit.grading.GraderException;
import dev.scaleit.grading.GraderProperties;
import dev.scaleit.grading.GraderResponses;
import dev.scaleit.grading.ImproveRequest;
import dev.scaleit.repo.AttemptRepository;
import dev.scaleit.repo.DimensionScoreRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Set;

/**
 * Executes one claimed job. The shape of every job is the same:
 *
 *   1. read the attempt (short transaction)
 *   2. call the grader (NO transaction or lock held during the slow network call)
 *   3. in ONE transaction: re-read, apply the state change (version-checked), and complete the job
 *      with our lease token. If either check fails, the whole transaction rolls back.
 *
 * Step 3 is why the old lost-update race can't happen: a stale writer either loses the
 * optimistic lock or no longer holds the lease, and its write is discarded instead of applied.
 * The work is at-least-once (a crash after step 2 repeats the call), and the state changes are
 * idempotent, so repeating a job is harmless; it just spends quota.
 */
@Component
public class JobRunner {

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);

    /** Failures that come from the grader's host, not the grader: it is down, restarting or waking up. */
    private static final Set<String> GRADER_NOT_ANSWERING = Set.of("GRADER_UNREACHABLE", "GRADER_HTTP_429",
            "GRADER_HTTP_502", "GRADER_HTTP_503", "GRADER_HTTP_504");

    private final AttemptRepository attempts;
    private final DimensionScoreRepository dimensionScores;
    private final JobQueue queue;
    private final GraderClient grader;
    private final GraderProperties props;
    private final GradingMetrics metrics;
    private final TransactionTemplate tx;

    public JobRunner(AttemptRepository attempts, DimensionScoreRepository dimensionScores, JobQueue queue,
                     GraderClient grader, GraderProperties props, GradingMetrics metrics,
                     PlatformTransactionManager txManager) {
        this.attempts = attempts;
        this.dimensionScores = dimensionScores;
        this.queue = queue;
        this.grader = grader;
        this.props = props;
        this.metrics = metrics;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Thrown inside a transaction to roll it back when our lease is gone. */
    static final class LeaseLostException extends RuntimeException {
        LeaseLostException(ClaimedJob job) {
            super("Lease lost for job " + job.id());
        }
    }

    public void run(ClaimedJob job) {
        MDC.put("requestId", job.requestId());
        long start = System.nanoTime();
        String outcome = "success";
        try {
            if (job.tries() > job.maxTries()) {
                // Claimed again after a crash on its final try: don't spend more quota on it.
                outcome = giveUp(job, new GraderException("RETRIES_EXHAUSTED", false,
                        "No tries left after " + job.maxTries() + " attempts"));
                return;
            }
            switch (job.kind()) {
                case GRADE -> grade(job);
                case IMPROVE -> improve(job);
            }
        } catch (GraderException e) {
            outcome = handleFailure(job, e);
        } catch (LeaseLostException e) {
            outcome = "lease_lost";
            log.warn("{}: another worker owns this job now; discarding our result", e.getMessage());
        } catch (OptimisticLockingFailureException e) {
            // Someone else changed the attempt between our read and our write. Our transaction rolled
            // back; retry so the next run sees the new state and decides again.
            outcome = handleFailure(job, new GraderException("CONCURRENT_UPDATE", true, e.getMessage()));
        } catch (RuntimeException e) {
            log.error("Unexpected error running job", e);
            outcome = handleFailure(job, new GraderException("INTERNAL", true, e.toString()));
        } finally {
            metrics.jobFinished(job.kind(), outcome, Duration.ofNanos(System.nanoTime() - start));
            MDC.remove("requestId");
        }
    }

    // ------------------------------------------------------------------ GRADE

    private void grade(ClaimedJob job) {
        Attempt attempt = attempts.findWithProblemById(job.attemptId()).orElse(null);
        if (attempt == null || !attempt.isPending()) {
            completeAlone(job); // already decided (e.g. a duplicate run): nothing to do
            return;
        }

        GraderResponses.Grade response = grader.grade(GradeRequest.of(attempt), job.requestId());
        GradeResult grade = response.toResult();
        GradeValidator.validate(grade);
        BigDecimal overall = GradeValidator.overall(grade, attempt.getRubricSnapshot().weights());
        GraderResponses.Usage usage = response.usageOrNone();

        Attempt saved = tx.execute(status -> {
            Attempt fresh = attempts.findById(job.attemptId()).orElseThrow();
            if (!fresh.isPending()) {
                requireLease(queue.complete(job), job);
                return null;
            }
            fresh.markGraded(grade, overall, usage.inputTokens(), usage.outputTokens());
            attempts.saveAndFlush(fresh); // UPDATE ... WHERE id = ? AND version = ?
            dimensionScores.replace(fresh.getId(), grade.dimensions());
            queue.enqueue(fresh.getId(), JobKind.IMPROVE, props.maxTries());
            requireLease(queue.complete(job), job);
            return fresh;
        });

        if (saved != null) {
            metrics.attemptGraded(saved);
            metrics.tokens(usage.inputTokens(), usage.outputTokens(), grade.model());
            log.info("Graded {} by {} (prompt {})", overall, grade.model(), grade.promptVersion());
        }
    }

    // ------------------------------------------------------------------ IMPROVE

    private void improve(ClaimedJob job) {
        Attempt attempt = attempts.findWithProblemById(job.attemptId()).orElse(null);
        if (attempt == null || !attempt.isGraded() || !attempt.isImprovementPending()) {
            completeAlone(job);
            return;
        }

        GraderResponses.Improve response = grader.improve(ImproveRequest.of(attempt), job.requestId());
        Improvement improvement = response.toImprovement();
        GradeValidator.validate(improvement);
        GraderResponses.Usage usage = response.usageOrNone();

        tx.executeWithoutResult(status -> {
            Attempt fresh = attempts.findById(job.attemptId()).orElseThrow();
            if (fresh.isImprovementPending()) {
                fresh.markImproved(improvement, usage.inputTokens(), usage.outputTokens());
                attempts.saveAndFlush(fresh);
            }
            requireLease(queue.complete(job), job);
        });
        metrics.tokens(usage.inputTokens(), usage.outputTokens(), response.model());
        log.info("Improvement {} by {}", improvement.kind(), response.model());
    }

    // ------------------------------------------------------------------ failure handling

    private String handleFailure(ClaimedJob job, GraderException e) {
        metrics.jobFailed(job.kind(), e.code());
        if (e.retryable() && job.tries() < job.maxTries()) {
            Duration delay = Backoff.delay(job.tries(), props.backoffBase(), props.backoffMax(), e.retryAfter());
            if (GRADER_NOT_ANSWERING.contains(e.code()) && delay.compareTo(props.wakeRetryDelay()) < 0) {
                delay = props.wakeRetryDelay(); // don't use up every try while the grader is still starting
            }
            if (!queue.retryLater(job, delay, e.getMessage())) {
                log.warn("Lease lost before rescheduling; the new owner will handle it");
                return "lease_lost";
            }
            log.warn("{} failed ({}), try {}/{}; retrying in {}s: {}", job.kind(), e.code(), job.tries(),
                    job.maxTries(), delay.toSeconds(), e.getMessage());
            return "retry";
        }
        return giveUp(job, e);
    }

    /** Dead-letter the job and record the outcome on the attempt, atomically. */
    private String giveUp(ClaimedJob job, GraderException e) {
        log.error("{} gave up after try {}/{} ({}): {}", job.kind(), job.tries(), job.maxTries(), e.code(),
                e.getMessage());
        try {
            Boolean killed = tx.execute(status -> {
                if (!queue.kill(job, e.code() + ": " + e.getMessage())) {
                    return false;
                }
                attempts.findById(job.attemptId()).ifPresent(a -> {
                    if (job.kind() == JobKind.GRADE && a.isPending()) {
                        a.markFailed(e.code(), e.userMessage());
                        attempts.saveAndFlush(a);
                    } else if (job.kind() == JobKind.IMPROVE && a.isImprovementPending()) {
                        a.markImprovementFailed(e.code());
                        attempts.saveAndFlush(a);
                    }
                });
                return true;
            });
            if (Boolean.TRUE.equals(killed) && job.kind() == JobKind.GRADE) {
                metrics.attemptFailed();
            }
            return Boolean.TRUE.equals(killed) ? "dead" : "lease_lost";
        } catch (OptimisticLockingFailureException race) {
            // The attempt changed under us; the lease will expire and the next run re-evaluates.
            log.warn("Attempt changed while dead-lettering; leaving it for the next claim");
            return "lease_lost";
        }
    }

    private void completeAlone(ClaimedJob job) {
        if (!queue.complete(job)) {
            throw new LeaseLostException(job);
        }
    }

    private static void requireLease(boolean stillOurs, ClaimedJob job) {
        if (!stillOurs) {
            throw new LeaseLostException(job);
        }
    }
}
