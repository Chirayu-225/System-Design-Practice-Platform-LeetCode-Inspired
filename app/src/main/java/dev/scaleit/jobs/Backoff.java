package dev.scaleit.jobs;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * Exponential backoff with "equal jitter": wait between half and all of base * 2^(tries-1), capped.
 * Jitter stops many failed jobs from retrying in lockstep and hammering a provider that just
 * came back (the thundering herd). A provider's Retry-After is a floor: never retry sooner than asked.
 */
public final class Backoff {

    private static final Duration MAX_RETRY_AFTER = Duration.ofMinutes(10);

    private Backoff() {
    }

    public static Duration delay(int tries, Duration base, Duration max, Duration retryAfter) {
        return delay(tries, base, max, retryAfter, ThreadLocalRandom.current());
    }

    static Duration delay(int tries, Duration base, Duration max, Duration retryAfter, RandomGenerator random) {
        int exponent = Math.min(Math.max(tries - 1, 0), 20);
        long cap = Math.min(max.toMillis(), base.toMillis() << exponent);
        long jittered = cap <= 1 ? cap : random.nextLong(cap / 2, cap + 1);
        long floor = retryAfter == null ? 0 : Math.min(retryAfter.toMillis(), MAX_RETRY_AFTER.toMillis());
        return Duration.ofMillis(Math.max(jittered, floor));
    }
}
