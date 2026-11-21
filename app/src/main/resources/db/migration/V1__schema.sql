CREATE TABLE problem (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    slug        VARCHAR(120) NOT NULL UNIQUE,
    title       VARCHAR(200) NOT NULL,
    category    VARCHAR(32)  NOT NULL CHECK (category IN ('DBMS', 'SDE', 'AI_ENGINEERING', 'AI_SECURITY')),
    level       VARCHAR(32)  NOT NULL CHECK (level IN ('LEARNER', 'EXPERIENCED', 'SENIOR')),
    prompt      TEXT         NOT NULL,
    -- Grading rubric: {"mustHave": [...], "tradeoffs": [...], "redFlags": [...], "expectations": "..."}
    rubric      JSONB        NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_problem_category_level ON problem (category, level);

CREATE TABLE attempt (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    problem_id     BIGINT       NOT NULL REFERENCES problem (id) ON DELETE CASCADE,
    answer         TEXT         NOT NULL,
    status         VARCHAR(16)  NOT NULL CHECK (status IN ('PENDING', 'GRADED', 'FAILED')),
    grade          JSONB,
    overall_score  NUMERIC(3, 1) CHECK (overall_score BETWEEN 0 AND 10),
    error_message  VARCHAR(500),
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    graded_at      TIMESTAMPTZ
);

CREATE INDEX idx_attempt_problem ON attempt (problem_id, created_at DESC);
-- Partial index: the stale-attempt sweeper only ever scans PENDING rows.
CREATE INDEX idx_attempt_pending ON attempt (created_at) WHERE status = 'PENDING';
