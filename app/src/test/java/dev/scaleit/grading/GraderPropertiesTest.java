package dev.scaleit.grading;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

/** The timing invariants that used to be implicit are now enforced at startup. */
class GraderPropertiesTest {

    private static GraderProperties props(String token, int request, int read, int lease) {
        return new GraderProperties("http://127.0.0.1:8000", token, Duration.ofSeconds(3),
                Duration.ofSeconds(request), Duration.ofSeconds(read), Duration.ofSeconds(lease),
                2, 5, Duration.ofSeconds(5), Duration.ofMinutes(5), Duration.ofSeconds(1), Duration.ofSeconds(20));
    }

    private static final String TOKEN = "a-strong-random-token-123";

    @Test
    void acceptsConsistentTimeouts() {
        assertDoesNotThrow(() -> props(TOKEN, 90, 95, 120));
    }

    @Test
    void refusesWeakOrMissingTokens() {
        for (String weak : new String[]{null, "", "dev-secret-change-me", "short"}) {
            assertThrows(IllegalStateException.class, () -> props(weak, 90, 95, 120), "token: " + weak);
        }
    }

    @Test
    void readTimeoutMustExceedTheBudgetGivenToPython() {
        assertThrows(IllegalStateException.class, () -> props(TOKEN, 90, 91, 120));
    }

    @Test
    void leaseMustOutliveTheLongestCall() {
        // Otherwise a second worker could reclaim the job while the first is still waiting.
        assertThrows(IllegalStateException.class, () -> props(TOKEN, 90, 95, 100));
    }
}
