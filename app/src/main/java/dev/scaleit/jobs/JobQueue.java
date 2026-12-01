package dev.scaleit.jobs;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * A durable work queue in Postgres (the grading_job table). No broker needed:
 *  - claim uses FOR UPDATE SKIP LOCKED, so any number of workers (threads or app instances)
 *    can poll at once and never take the same job twice;
 *  - a claim is a lease; if the worker dies, the lease expires and the job is claimed again;
 *  - every write back is a compare-and-set on the lease token.
 *
 * Methods join the caller's transaction (JdbcTemplate uses the same connection as JPA), which is
 * what lets "save the grade" and "mark the job done" commit or roll back together.
 */
@Repository
public class JobQueue {


    private final JdbcTemplate jdbc;

    public JobQueue(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Insert a job unless one of this kind already exists for the attempt (idempotent). */
    public void enqueue(long attemptId, JobKind kind, int maxTries) {
        jdbc.update("""
                INSERT INTO grading_job (attempt_id, kind, max_tries)
                VALUES (?, ?, ?)
                ON CONFLICT (attempt_id, kind) DO NOTHING
                """, attemptId, kind.name(), maxTries);
    }

    /**
     * Claim up to {@code limit} jobs: due QUEUED ones, plus RUNNING ones whose lease expired
     * (their worker crashed or was restarted). Each claim counts as a try.
     */
    public List<ClaimedJob> claim(int limit, Duration lease) {
        UUID token = UUID.randomUUID();
        return jdbc.query("""
                UPDATE grading_job j
                   SET status       = 'RUNNING',
                       tries        = j.tries + 1,
                       lease_token  = ?,
                       locked_until = now() + (? * interval '1 millisecond'),
                       updated_at   = now()
                 WHERE j.id IN (
                       SELECT id FROM grading_job
                        WHERE (status = 'QUEUED'  AND next_run_at  <= now())
                           OR (status = 'RUNNING' AND locked_until <  now())
                        ORDER BY next_run_at
                        LIMIT ?
                        FOR UPDATE SKIP LOCKED)
                RETURNING j.id, j.attempt_id, j.kind, j.tries, j.max_tries
                """,
                (rs, i) -> new ClaimedJob(rs.getLong("id"), rs.getLong("attempt_id"),
                        JobKind.valueOf(rs.getString("kind")), rs.getInt("tries"), rs.getInt("max_tries"), token),
                token, lease.toMillis(), limit);
    }

    /** @return false if we no longer hold the lease (the caller must roll back). */
    public boolean complete(ClaimedJob job) {
        return jdbc.update("""
                UPDATE grading_job
                   SET status = 'DONE', lease_token = NULL, locked_until = NULL, last_error = NULL, updated_at = now()
                 WHERE id = ? AND lease_token = ? AND status = 'RUNNING'
                """, job.id(), job.leaseToken()) == 1;
    }

    /** Put the job back in the queue to run again after {@code delay}. */
    public boolean retryLater(ClaimedJob job, Duration delay, String error) {
        return jdbc.update("""
                UPDATE grading_job
                   SET status = 'QUEUED', next_run_at = now() + (? * interval '1 millisecond'),
                       lease_token = NULL, locked_until = NULL, last_error = ?, updated_at = now()
                 WHERE id = ? AND lease_token = ? AND status = 'RUNNING'
                """, delay.toMillis(), truncate(error), job.id(), job.leaseToken()) == 1;
    }

    /**
     * Hand a job back on graceful shutdown: runnable again right away, and the try is refunded, because
     * stopping the app is not the job's fault. A no-op (false) if we no longer hold the lease.
     */
    public boolean release(ClaimedJob job) {
        return jdbc.update("""
                UPDATE grading_job
                   SET status = 'QUEUED', next_run_at = now(), tries = greatest(tries - 1, 0),
                       lease_token = NULL, locked_until = NULL, updated_at = now()
                 WHERE id = ? AND lease_token = ? AND status = 'RUNNING'
                """, job.id(), job.leaseToken()) == 1;
    }

    /** Dead-letter: stop retrying. The row stays for inspection (SELECT * FROM grading_job WHERE status='DEAD'). */
    public boolean kill(ClaimedJob job, String error) {
        return jdbc.update("""
                UPDATE grading_job
                   SET status = 'DEAD', lease_token = NULL, locked_until = NULL, last_error = ?, updated_at = now()
                 WHERE id = ? AND lease_token = ? AND status = 'RUNNING'
                """, truncate(error), job.id(), job.leaseToken()) == 1;
    }

    /** Jobs not yet finished. Used for load shedding and the queue-depth gauge. */
    public long countOpen() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM grading_job WHERE status IN ('QUEUED', 'RUNNING')", Long.class);
        return n == null ? 0 : n;
    }

    public long countDead() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM grading_job WHERE status = 'DEAD'", Long.class);
        return n == null ? 0 : n;
    }

    private static String truncate(String s) {
        return s == null ? null : s.substring(0, Math.min(s.length(), 500));
    }
}
