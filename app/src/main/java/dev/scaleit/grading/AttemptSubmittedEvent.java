package dev.scaleit.grading;

/**
 * Published after a submit commits, to wake the job poller right away instead of at its next tick.
 * It's only a hint: if it's lost (e.g. a crash right after commit), the poller still finds the job
 * in the table. The table is the source of truth; the event just cuts latency.
 */
public record AttemptSubmittedEvent(Long attemptId) {
}
