package dev.scaleit.jobs;

import dev.scaleit.IntegrationTestBase;
import dev.scaleit.domain.Attempt;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Rules the database enforces even if application code gets them wrong. */
class DatabaseConstraintsIT extends IntegrationTestBase {

    @Test
    void staleAttemptWriteIsRejectedByVersionCheck() {
        long id = newAttempt().getId();
        Attempt first = attempts.findById(id).orElseThrow();
        Attempt stale = attempts.findById(id).orElseThrow(); // a second copy, read at the same version

        first.markFailed("FIRST", "first writer");
        attempts.saveAndFlush(first);

        stale.markFailed("SECOND", "stale writer");
        assertThrows(OptimisticLockingFailureException.class, () -> attempts.saveAndFlush(stale));
        assertEquals("FIRST", attempts.findById(id).orElseThrow().getErrorCode(), "first write kept");
    }

    @Test
    void idempotencyKeyIsUnique() {
        UUID key = UUID.randomUUID();
        attempts.saveAndFlush(new Attempt(problem(LIBRARY), ANSWER, key));
        assertThrows(DataIntegrityViolationException.class,
                () -> attempts.saveAndFlush(new Attempt(problem(LIBRARY), ANSWER, key)));
    }

    @Test
    void problemWithAttemptsCannotBeDeleted() {
        newAttempt();
        long problemId = problem(LIBRARY).getId();
        // Rolled back either way, so a broken constraint can't delete a seed problem from the test database.
        assertThrows(DataIntegrityViolationException.class, () -> tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.update("DELETE FROM problem WHERE id = ?", problemId);
        }));
        assertTrue(problems.findById(problemId).isPresent());
    }
}
