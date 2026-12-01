package dev.scaleit.web;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class SlidingWindowLimiterTest {

    @Test
    void exhaustedOnlyAfterTheLimitAndResetClears() {
        SubmissionRateLimiterTest.MutableClock clock = new SubmissionRateLimiterTest.MutableClock();
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(2, Duration.ofMinutes(1), clock);
        assertFalse(limiter.isExhausted("k"), "unknown key");
        limiter.tryAcquire("k");
        assertFalse(limiter.isExhausted("k"));
        limiter.tryAcquire("k");
        assertTrue(limiter.isExhausted("k"));
        limiter.reset("k");
        assertFalse(limiter.isExhausted("k"));
    }

    @Test
    void idleKeysAreSweptSoMemoryStaysBounded() {
        SubmissionRateLimiterTest.MutableClock clock = new SubmissionRateLimiterTest.MutableClock();
        SlidingWindowLimiter limiter = new SlidingWindowLimiter(5, Duration.ofMinutes(1), clock);
        for (int i = 0; i < 1_000; i++) {
            limiter.tryAcquire("client-" + i);
        }
        assertEquals(1_000, limiter.trackedKeys());

        clock.now = clock.now.plusSeconds(120); // every window has emptied
        for (int i = 0; i < 300; i++) {
            limiter.tryAcquire("fresh");
        }
        assertEquals(1, limiter.trackedKeys(), "only the active key is left");
    }
}
