package dev.scaleit.jobs;

import java.util.UUID;

/**
 * A job this worker currently owns. leaseToken is a fencing token: every write back to the
 * job row must present it, so a worker whose lease expired (and was reclaimed) can't clobber
 * the new owner's work.
 */
public record ClaimedJob(long id, long attemptId, JobKind kind, int tries, int maxTries, UUID leaseToken) {

    /** Correlation id sent to the grader and written to every log line about this job. */
    public String requestId() {
        return "attempt-" + attemptId + "-job-" + id + "-try-" + tries;
    }
}
