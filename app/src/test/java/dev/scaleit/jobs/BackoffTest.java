package dev.scaleit.jobs;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class BackoffTest {

    private static final Duration BASE = Duration.ofSeconds(5);
    private static final Duration MAX = Duration.ofMinutes(5);

    @RepeatedTest(50)
    void growsExponentiallyWithJitterBetweenHalfAndFull() {
        Random random = new Random();
        for (int tries = 1; tries <= 5; tries++) {
            long cap = BASE.toMillis() << (tries - 1);
            long ms = Backoff.delay(tries, BASE, MAX, null, random).toMillis();
            assertTrue(ms >= cap / 2 && ms <= cap, "tries=" + tries + " delay=" + ms);
        }
    }

    @Test
    void isCappedAtMax() {
        assertTrue(Backoff.delay(30, BASE, MAX, null, new Random(1)).compareTo(MAX) <= 0);
    }

    @Test
    void neverRetriesSoonerThanRetryAfter() {
        assertEquals(Duration.ofSeconds(40), Backoff.delay(1, BASE, MAX, Duration.ofSeconds(40), new Random(1)));
    }

    @Test
    void retryAfterIsBoundedSoABadHeaderCantParkAJobForever() {
        assertEquals(Duration.ofMinutes(10), Backoff.delay(1, BASE, MAX, Duration.ofDays(1), new Random(1)));
    }
}
