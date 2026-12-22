package dev.scaleit.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Admission control for submissions.
 * perClient/window: rate limit per client IP. maxBacklog: load shedding, refuse new work once
 * this many jobs are queued or running (free-tier quotas can't drain a big backlog anyway).
 * dailyLimit: new gradings per UTC day for everyone together, 0 = no limit.
 */
@ConfigurationProperties(prefix = "scaleit.submissions")
public record SubmissionProperties(int perClient, Duration window, int maxBacklog, int dailyLimit) {

    public SubmissionProperties {
        if (perClient < 1 || maxBacklog < 1 || dailyLimit < 0 || window == null || window.isZero() || window.isNegative()) {
            throw new IllegalStateException("scaleit.submissions.* must be positive (daily-limit: 0 or more)");
        }
    }
}
