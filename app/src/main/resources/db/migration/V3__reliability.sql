-- V3: make grading durable, auditable and safe under concurrency.
-- Never edit V1/V2: Flyway checksums them. Every schema change is a new migration.

-- ============ attempt: optimistic locking, idempotency, audit trail, split improvement ============

ALTER TABLE attempt
    -- @Version column: every UPDATE becomes "... WHERE id = ? AND version = ?", so two writers
    -- can never silently overwrite each other (fixes the sweeper/worker lost update).
    ADD COLUMN version            BIGINT      NOT NULL DEFAULT 0,
    -- Client-generated key: a double submit or retried POST returns the same attempt instead of a second paid grade.
    ADD COLUMN idempotency_key    UUID,
    -- Snapshot of the rubric at submission time: editing a problem later can't change what an old grade meant.
    ADD COLUMN rubric_snapshot    JSONB,
    ADD COLUMN prompt_version     VARCHAR(40),
    ADD COLUMN grade_model        VARCHAR(80),
    ADD COLUMN input_tokens       INT         NOT NULL DEFAULT 0,
    ADD COLUMN output_tokens      INT         NOT NULL DEFAULT 0,
    -- Machine-readable failure reason; error_message holds only the user-safe text.
    ADD COLUMN error_code         VARCHAR(40),
    -- The improvement is produced by its own job, after the score is saved.
    ADD COLUMN improvement        JSONB,
    ADD COLUMN improvement_status VARCHAR(16) CHECK (improvement_status IN ('PENDING', 'DONE', 'FAILED'));

ALTER TABLE attempt ADD CONSTRAINT uq_attempt_idempotency_key UNIQUE (idempotency_key);

-- Backfill: move the improvement out of old grade JSON, and snapshot the current rubric.
UPDATE attempt
   SET improvement = grade -> 'improvement',
       improvement_status = 'DONE',
       grade = grade - 'improvement'
 WHERE grade ? 'improvement';

UPDATE attempt a
   SET rubric_snapshot = p.rubric
  FROM problem p
 WHERE p.id = a.problem_id AND a.rubric_snapshot IS NULL;

ALTER TABLE attempt ALTER COLUMN rubric_snapshot SET NOT NULL;

-- The old in-memory sweeper index is no longer used.
DROP INDEX IF EXISTS idx_attempt_pending;
CREATE INDEX idx_attempt_created ON attempt (created_at DESC);

-- ============ problem: history must survive problem removal ============

ALTER TABLE problem ADD COLUMN archived_at TIMESTAMPTZ;

ALTER TABLE attempt DROP CONSTRAINT attempt_problem_id_fkey;
ALTER TABLE attempt ADD CONSTRAINT attempt_problem_id_fkey
    FOREIGN KEY (problem_id) REFERENCES problem (id) ON DELETE RESTRICT;

-- ============ grading_job: the durable work queue ============
-- The attempt row says WHAT happened; a job row says what work is still OWED.
-- Workers claim rows with FOR UPDATE SKIP LOCKED and hold a time-limited lease. If a worker dies,
-- the lease expires and another worker reclaims the job: nothing is lost on a crash or restart.

CREATE TABLE grading_job (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    attempt_id    BIGINT      NOT NULL REFERENCES attempt (id) ON DELETE CASCADE,
    kind          VARCHAR(16) NOT NULL CHECK (kind IN ('GRADE', 'IMPROVE')),
    status        VARCHAR(16) NOT NULL DEFAULT 'QUEUED' CHECK (status IN ('QUEUED', 'RUNNING', 'DONE', 'DEAD')),
    tries         INT         NOT NULL DEFAULT 0,
    max_tries     INT         NOT NULL DEFAULT 5,
    next_run_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- Lease: who holds the job, and until when. lease_token is a fencing token: a worker whose lease
    -- expired can't complete the job, because its token no longer matches.
    lease_token   UUID,
    locked_until  TIMESTAMPTZ,
    last_error    VARCHAR(500),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_job_attempt_kind UNIQUE (attempt_id, kind)
);

-- The poller's two questions: "what is due?" and "whose lease expired?". Partial indexes keep them tiny.
CREATE INDEX idx_job_due     ON grading_job (next_run_at)  WHERE status = 'QUEUED';
CREATE INDEX idx_job_running ON grading_job (locked_until) WHERE status = 'RUNNING';

-- Old attempts still PENDING were lost by the in-memory queue; give them a job so they get graded.
INSERT INTO grading_job (attempt_id, kind)
SELECT id, 'GRADE' FROM attempt WHERE status = 'PENDING';

-- ============ per-dimension scores, queryable ("what is my weakest area?") ============

CREATE TABLE attempt_dimension_score (
    attempt_id  BIGINT      NOT NULL REFERENCES attempt (id) ON DELETE CASCADE,
    dimension   VARCHAR(32) NOT NULL,
    score       SMALLINT    NOT NULL CHECK (score BETWEEN 0 AND 10),
    PRIMARY KEY (attempt_id, dimension)
);

CREATE INDEX idx_dimension_score_dimension ON attempt_dimension_score (dimension);

INSERT INTO attempt_dimension_score (attempt_id, dimension, score)
SELECT a.id, d ->> 'key', (d ->> 'score')::SMALLINT
  FROM attempt a, jsonb_array_elements(a.grade -> 'dimensions') AS d
 WHERE a.status = 'GRADED' AND a.grade IS NOT NULL;
