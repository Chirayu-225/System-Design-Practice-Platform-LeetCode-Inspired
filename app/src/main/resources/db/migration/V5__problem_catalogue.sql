-- V5: an open-ended problem catalogue.
-- Problems now come from four sources (seed migrations, admins, the AI generator, users) and move
-- through a review lifecycle before learners see them. Only PUBLISHED problems are listed or gradable.
--
--   DRAFT --submit--> IN_REVIEW --publish--> PUBLISHED --archive--> ARCHIVED
--     \__________________________\--reject--> REJECTED
--
-- The 12 seed problems become PUBLISHED / SEED, so nothing changes for them.

ALTER TABLE problem
    ADD COLUMN status       VARCHAR(16) NOT NULL DEFAULT 'PUBLISHED'
        CHECK (status IN ('DRAFT', 'IN_REVIEW', 'PUBLISHED', 'REJECTED', 'ARCHIVED')),
    ADD COLUMN source       VARCHAR(16) NOT NULL DEFAULT 'SEED'
        CHECK (source IN ('SEED', 'ADMIN', 'AI', 'USER')),
    -- Shown to the author when a problem is rejected or sent back.
    ADD COLUMN review_note  VARCHAR(500),
    -- Result of grading a deliberately weak answer against this rubric (see ProblemReviewService).
    ADD COLUMN dry_run      JSONB,
    ADD COLUMN published_at TIMESTAMPTZ,
    ADD COLUMN updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- Full-text search over title (weighted higher) and prompt. Generated, so it can never go stale.
    ADD COLUMN search tsvector GENERATED ALWAYS AS (
        setweight(to_tsvector('english', title), 'A') || setweight(to_tsvector('english', prompt), 'B')
    ) STORED;

UPDATE problem SET status = 'ARCHIVED' WHERE archived_at IS NOT NULL;
UPDATE problem SET published_at = created_at WHERE status = 'PUBLISHED';

-- New rows must say where they came from and what state they are in.
ALTER TABLE problem ALTER COLUMN status DROP DEFAULT;
ALTER TABLE problem ALTER COLUMN source DROP DEFAULT;

-- archived_at is kept (older code and history views use it); it must agree with the status.
ALTER TABLE problem ADD CONSTRAINT ck_problem_archived
    CHECK ((status = 'ARCHIVED') = (archived_at IS NOT NULL));
ALTER TABLE problem ADD CONSTRAINT ck_problem_published
    CHECK (status <> 'PUBLISHED' OR published_at IS NOT NULL);

CREATE INDEX idx_problem_search ON problem USING GIN (search);
-- The board's default listing: published problems by category and level.
CREATE INDEX idx_problem_published ON problem (category, level, title) WHERE status = 'PUBLISHED';
-- The admin review queue.
CREATE INDEX idx_problem_review ON problem (status, updated_at) WHERE status IN ('DRAFT', 'IN_REVIEW');

-- ============ tags: a controlled vocabulary, so filters stay useful as the catalogue grows ============

CREATE TABLE tag (
    slug  VARCHAR(40) PRIMARY KEY CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    label VARCHAR(60) NOT NULL
);

CREATE TABLE problem_tag (
    problem_id BIGINT      NOT NULL REFERENCES problem (id) ON DELETE CASCADE,
    tag        VARCHAR(40) NOT NULL REFERENCES tag (slug) ON UPDATE CASCADE,
    PRIMARY KEY (problem_id, tag)
);

-- "Which problems have this tag?" (the PK already answers "which tags does this problem have?").
CREATE INDEX idx_problem_tag_tag ON problem_tag (tag, problem_id);

INSERT INTO tag (slug, label) VALUES
    ('api-design', 'API design'),
    ('schema-design', 'Schema design'),
    ('indexing', 'Indexing'),
    ('transactions', 'Transactions'),
    ('consistency', 'Consistency'),
    ('caching', 'Caching'),
    ('sharding', 'Sharding'),
    ('replication', 'Replication'),
    ('multi-region', 'Multi-region'),
    ('queues', 'Queues & streams'),
    ('idempotency', 'Idempotency'),
    ('rate-limiting', 'Rate limiting'),
    ('real-time', 'Real-time'),
    ('geo', 'Geospatial'),
    ('payments', 'Payments'),
    ('storage', 'Storage'),
    ('search', 'Search'),
    ('observability', 'Observability'),
    ('rag', 'RAG'),
    ('vector-search', 'Vector search'),
    ('llm-ops', 'LLM ops'),
    ('evals', 'Evals'),
    ('prompt-injection', 'Prompt injection'),
    ('access-control', 'Access control'),
    ('threat-modeling', 'Threat modeling');

INSERT INTO problem_tag (problem_id, tag)
SELECT p.id, t.tag
  FROM problem p
  JOIN (VALUES
        ('library-management-db', 'schema-design'), ('library-management-db', 'indexing'),
        ('order-inventory-consistency', 'transactions'), ('order-inventory-consistency', 'consistency'),
        ('order-inventory-consistency', 'idempotency'),
        ('multi-region-payments-ledger', 'payments'), ('multi-region-payments-ledger', 'multi-region'),
        ('multi-region-payments-ledger', 'consistency'), ('multi-region-payments-ledger', 'replication'),
        ('url-shortener', 'api-design'), ('url-shortener', 'caching'), ('url-shortener', 'storage'),
        ('realtime-chat', 'real-time'), ('realtime-chat', 'queues'), ('realtime-chat', 'sharding'),
        ('ride-hailing-dispatch', 'geo'), ('ride-hailing-dispatch', 'real-time'), ('ride-hailing-dispatch', 'sharding'),
        ('college-faq-rag-bot', 'rag'), ('college-faq-rag-bot', 'vector-search'),
        ('enterprise-rag-platform', 'rag'), ('enterprise-rag-platform', 'access-control'),
        ('enterprise-rag-platform', 'evals'),
        ('llm-gateway-platform', 'llm-ops'), ('llm-gateway-platform', 'rate-limiting'),
        ('llm-gateway-platform', 'observability'),
        ('support-bot-prompt-injection', 'prompt-injection'), ('support-bot-prompt-injection', 'access-control'),
        ('agent-tool-guardrails', 'prompt-injection'), ('agent-tool-guardrails', 'threat-modeling'),
        ('llm-redteam-monitoring-platform', 'evals'), ('llm-redteam-monitoring-platform', 'observability'),
        ('llm-redteam-monitoring-platform', 'threat-modeling')
       ) AS t (slug, tag) ON t.slug = p.slug;
