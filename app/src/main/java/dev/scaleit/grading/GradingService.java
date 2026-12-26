package dev.scaleit.grading;

import dev.scaleit.domain.Attempt;
import dev.scaleit.domain.Problem;
import dev.scaleit.jobs.JobKind;
import dev.scaleit.jobs.JobQueue;
import dev.scaleit.repo.AttemptRepository;
import dev.scaleit.web.SubmissionProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

/** Accepts submissions. Grading itself happens in jobs.JobRunner. */
@Service
public class GradingService {

    /** The same idempotency key was reused with a different answer. */
    public static class IdempotencyConflictException extends RuntimeException {
    }

    /** Too much work is already queued: refuse new work now rather than fail it later. */
    public static class OverloadedException extends RuntimeException {
    }

    /** Today's gradings (all users together) are used up. */
    public static class DailyLimitException extends RuntimeException {
    }

    /** This user's gradings for today are used up; others can still submit. */
    public static class UserDailyLimitException extends RuntimeException {
        private final int limit;

        public UserDailyLimitException(int limit) {
            this.limit = limit;
        }

        public int limit() {
            return limit;
        }
    }

    private final AttemptRepository attempts;
    private final JobQueue queue;
    private final GraderProperties graderProps;
    private final SubmissionProperties submissionProps;
    private final ApplicationEventPublisher events;

    public GradingService(AttemptRepository attempts, JobQueue queue, GraderProperties graderProps,
                          SubmissionProperties submissionProps, ApplicationEventPublisher events) {
        this.attempts = attempts;
        this.queue = queue;
        this.graderProps = graderProps;
        this.submissionProps = submissionProps;
        this.events = events;
    }

    /**
     * Saves the attempt AND its grading job in one transaction: either both exist or neither does.
     * This is the outbox idea: the intent to do work is recorded durably, atomically with the data,
     * before any side effect (the LLM call) happens.
     *
     * A concurrent duplicate with the same key loses on the unique constraint; the caller handles
     * that with {@link #findExisting}.
     */
    @Transactional
    public Attempt submit(Problem problem, String answer, UUID idempotencyKey) {
        return submit(problem, answer, idempotencyKey, null);
    }

    @Transactional
    public Attempt submit(Problem problem, String answer, UUID idempotencyKey, Long userId) {
        Optional<Attempt> existing = findExisting(idempotencyKey, answer, userId);
        if (existing.isPresent()) {
            return existing.get();
        }
        if (queue.countOpen() >= submissionProps.maxBacklog()) {
            throw new OverloadedException();
        }
        int perUser = userId == null ? 0 : submissionProps.perUserDaily();
        if (submissionProps.dailyLimit() > 0 || perUser > 0) {
            // Counted from the attempt table, so the limits survive restarts and sleeping hosts.
            attempts.lockDailyQuota();
            Instant today = Instant.now().truncatedTo(ChronoUnit.DAYS);
            if (perUser > 0 && attempts.countByUserIdAndCreatedAtGreaterThanEqual(userId, today) >= perUser) {
                throw new UserDailyLimitException(perUser);
            }
            if (submissionProps.dailyLimit() > 0
                    && attempts.countByCreatedAtGreaterThanEqual(today) >= submissionProps.dailyLimit()) {
                throw new DailyLimitException();
            }
        }
        Attempt attempt = attempts.saveAndFlush(new Attempt(problem, answer, idempotencyKey, userId));
        queue.enqueue(attempt.getId(), JobKind.GRADE, graderProps.maxTries());
        events.publishEvent(new AttemptSubmittedEvent(attempt.getId()));
        return attempt;
    }

    @Transactional(readOnly = true)
    public Optional<Attempt> findExisting(UUID idempotencyKey, String answer) {
        return findExisting(idempotencyKey, answer, null);
    }

    /**
     * A replayed request returns the original attempt, but only if it carries the same answer and
     * comes from the same user: a key is never a way to read someone else's attempt.
     */
    @Transactional(readOnly = true)
    public Optional<Attempt> findExisting(UUID idempotencyKey, String answer, Long userId) {
        if (idempotencyKey == null) {
            return Optional.empty();
        }
        Optional<Attempt> existing = attempts.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent() && (!existing.get().getAnswer().equals(answer)
                || !java.util.Objects.equals(existing.get().getUserId(), userId))) {
            throw new IdempotencyConflictException();
        }
        return existing;
    }
}
