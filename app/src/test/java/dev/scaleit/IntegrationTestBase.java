package dev.scaleit;

import dev.scaleit.domain.Attempt;
import dev.scaleit.domain.Problem;
import dev.scaleit.grading.GraderClient;
import dev.scaleit.repo.AttemptRepository;
import dev.scaleit.repo.ProblemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * Base for integration tests: the full Spring app against a real Postgres (scaleit_test), with
 * Flyway migrations applied, so the SQL that unit tests can't check (SKIP LOCKED, leases,
 * @Version, constraints) runs for real. Only the grader is faked.
 *
 * Every test starts from empty attempt, job and user tables, with only the seed problems (V2/V4/V5).
 */
@SpringBootTest
@ActiveProfiles("it")
public abstract class IntegrationTestBase {

    protected static final String LIBRARY = "library-management-db";
    protected static final String ANSWER = "Tables: Book(id, isbn, title), Member(id, name), "
            + "Loan(id, book_id FK, member_id FK, borrowed_at, due_date, returned_at NULL). Index on (due_date) "
            + "WHERE returned_at IS NULL for the overdue query.";

    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected TransactionTemplate tx;
    @Autowired
    protected ProblemRepository problems;
    @Autowired
    protected AttemptRepository attempts;

    /** The only fake: no Python grader or API key needed. Reset after every test. */
    @MockitoBean
    protected GraderClient grader;

    @BeforeEach
    void startFromEmptyTables() {
        String db = jdbc.queryForObject("SELECT current_database()", String.class);
        if (db == null || !db.endsWith("_test")) {
            // Safety net: a wrong TEST_DB_URL must never wipe the real database.
            throw new IllegalStateException("Refusing to delete data in database '" + db
                    + "': integration tests only run against a database whose name ends in _test");
        }
        jdbc.execute("TRUNCATE grading_job, attempt_dimension_score, attempt RESTART IDENTITY CASCADE");
        // Not TRUNCATE ... CASCADE here: problem.created_by references app_user, and a cascade would wipe the seed problems.
        jdbc.update("DELETE FROM problem WHERE source <> 'SEED'");
        jdbc.update("DELETE FROM app_user");
    }

    protected Problem problem(String slug) {
        return problems.findBySlug(slug).orElseThrow(() -> new IllegalStateException("seed problem missing: " + slug));
    }

    /** A PENDING attempt with no job and no wake-up event: the test decides what happens next. */
    protected Attempt newAttempt() {
        return attempts.saveAndFlush(new Attempt(problem(LIBRARY), ANSWER, UUID.randomUUID()));
    }

    protected String jobStatus(long jobId) {
        return jdbc.queryForObject("SELECT status FROM grading_job WHERE id = ?", String.class, jobId);
    }
}
