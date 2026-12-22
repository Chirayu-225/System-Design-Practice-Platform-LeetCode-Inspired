package dev.scaleit.grading;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.Set;

/**
 * Grader settings, with the timing invariants checked at startup. These used to be implicit
 * ("the read timeout happens to be shorter than the sweeper cutoff"); now a config that breaks
 * them stops the app from starting instead of causing a silent race in production.
 */
@ConfigurationProperties(prefix = "grader")
public record GraderProperties(
        String baseUrl,
        String token,
        Duration connectTimeout,
        /* Budget sent to Python in X-Timeout-Ms. Python stops working when it runs out. */
        Duration requestTimeout,
        /* How long Spring waits for the HTTP response. Must exceed requestTimeout. */
        Duration readTimeout,
        /* How long a claimed job is owned by one worker. Must exceed readTimeout. */
        Duration lease,
        /* Bulkhead: grading jobs running at once in this app instance. */
        int maxConcurrency,
        /* Attempts per job before it is dead-lettered. */
        int maxTries,
        Duration backoffBase,
        Duration backoffMax,
        Duration pollInterval,
        /* Least delay before a retry when the grader did not answer at all (e.g. waking from sleep). */
        Duration wakeRetryDelay) {

    static final Set<String> WEAK_TOKENS = Set.of("dev-secret-change-me", "change-me", "changeme", "secret");

    public GraderProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("grader.base-url is required");
        }
        if (token == null || token.isBlank() || token.length() < 16 || WEAK_TOKENS.contains(token)) {
            throw new IllegalStateException("GRADER_TOKEN is missing or weak. Set a random value of 16+ "
                    + "characters in the .env file at the project root (run.cmd generates one on first run).");
        }
        require(readTimeout.compareTo(requestTimeout.plusSeconds(2)) >= 0,
                "grader.read-timeout must be at least grader.request-timeout + 2s, "
                        + "so Spring is still listening when Python answers at its deadline");
        require(lease.compareTo(readTimeout.plusSeconds(10)) >= 0,
                "grader.lease must be at least grader.read-timeout + 10s, or a job can be reclaimed "
                        + "by a second worker while the first is still waiting on the grader");
        require(maxConcurrency >= 1 && maxConcurrency <= 32, "grader.max-concurrency must be 1..32");
        require(maxTries >= 1 && maxTries <= 20, "grader.max-tries must be 1..20");
        require(!backoffBase.isNegative() && backoffMax.compareTo(backoffBase) >= 0,
                "grader.backoff-max must be >= grader.backoff-base");
        require(wakeRetryDelay != null && !wakeRetryDelay.isNegative(), "grader.wake-retry-delay must be >= 0");
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new IllegalStateException(message);
        }
    }
}
