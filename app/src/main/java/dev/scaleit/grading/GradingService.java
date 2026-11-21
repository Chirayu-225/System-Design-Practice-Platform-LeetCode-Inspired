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
        Optional<Attempt> existing = findExisting(idempotencyKey, answer);
        if (existing.isPresent()) {
            return existing.get();
        }
        if (queue.countOpen() >= submissionProps.maxBacklog()) {
            throw new OverloadedException();
        }
        Attempt attempt = attempts.saveAndFlush(new Attempt(problem, answer, idempotencyKey));
        queue.enqueue(attempt.getId(), JobKind.GRADE, graderProps.maxTries());
        events.publishEvent(new AttemptSubmittedEvent(attempt.getId()));
        return attempt;
    }

    /** A replayed request returns the original attempt, but only if it carries the same answer. */
    @Transactional(readOnly = true)
    public Optional<Attempt> findExisting(UUID idempotencyKey, String answer) {
        if (idempotencyKey == null) {
            return Optional.empty();
        }
        Optional<Attempt> existing = attempts.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent() && !existing.get().getAnswer().equals(answer)) {
            throw new IdempotencyConflictException();
        }
        return existing;
    }
}
