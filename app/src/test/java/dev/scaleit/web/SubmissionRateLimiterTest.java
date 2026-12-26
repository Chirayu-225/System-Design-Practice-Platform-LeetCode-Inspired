package dev.scaleit.web;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class SubmissionRateLimiterTest {

    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-22T00:00:00Z");
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    @Test
    void allowsUpToTheLimitPerWindowThenRecovers() {
        MutableClock clock = new MutableClock();
        SubmissionRateLimiter limiter = new SubmissionRateLimiter(
                new SubmissionProperties(3, Duration.ofMinutes(1), 20, 0, 0), clock);

        assertTrue(limiter.tryAcquire("a"));
        assertTrue(limiter.tryAcquire("a"));
        assertTrue(limiter.tryAcquire("a"));
        assertFalse(limiter.tryAcquire("a"));
        assertTrue(limiter.tryAcquire("b"), "limits are per client");

        clock.now = clock.now.plusSeconds(61);
        assertTrue(limiter.tryAcquire("a"), "old submissions slide out of the window");
    }
}
