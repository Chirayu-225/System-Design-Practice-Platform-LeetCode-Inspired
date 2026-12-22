package dev.scaleit.web;

import dev.scaleit.IntegrationTestBase;
import dev.scaleit.grading.GradingService;
import dev.scaleit.grading.GradingService.DailyLimitException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The global cap on new gradings per UTC day. */
@TestPropertySource(properties = {"scaleit.submissions.daily-limit=2", "grader.poll-initial-delay=PT1H"})
class DailyLimitIT extends IntegrationTestBase {

    @Autowired
    GradingService grading;

    @Test
    void refusesNewGradingsOnceTheDayIsUsedUpButStillReplaysAcceptedOnes() {
        UUID first = UUID.randomUUID();
        grading.submit(problem(LIBRARY), ANSWER, first);
        grading.submit(problem(LIBRARY), ANSWER, UUID.randomUUID());

        assertThrows(DailyLimitException.class, () -> grading.submit(problem(LIBRARY), ANSWER, UUID.randomUUID()));
        assertDoesNotThrow(() -> grading.submit(problem(LIBRARY), ANSWER, first), "a replay costs nothing");
        assertEquals(2, attempts.count());

        // Yesterday's gradings don't count against today.
        jdbc.update("UPDATE attempt SET created_at = created_at - interval '1 day'");
        assertDoesNotThrow(() -> grading.submit(problem(LIBRARY), ANSWER, UUID.randomUUID()));
    }
}
