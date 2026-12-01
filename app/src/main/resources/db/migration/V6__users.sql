-- V6: user accounts. Attempts, history and progress become per user, and users can submit problems.

CREATE TABLE app_user (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username      VARCHAR(30)  NOT NULL CHECK (username ~ '^[A-Za-z0-9_.-]{3,30}$'),
    -- "pbkdf2-sha256$<iterations>$<salt b64>$<hash b64>", see PasswordHasher.
    password_hash VARCHAR(200) NOT NULL,
    role          VARCHAR(16)  NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- "Alice" and "alice" are the same account.
CREATE UNIQUE INDEX uq_app_user_username ON app_user (lower(username));

-- Attempts made before accounts existed have no owner. AdminBootstrap gives them to the first admin.
ALTER TABLE attempt ADD COLUMN user_id BIGINT REFERENCES app_user (id) ON DELETE RESTRICT;
CREATE INDEX idx_attempt_user ON attempt (user_id, created_at DESC);
CREATE INDEX idx_attempt_user_problem ON attempt (user_id, problem_id);

-- Who wrote a problem (admins and users); NULL for seed and AI-generated problems.
ALTER TABLE problem ADD COLUMN created_by BIGINT REFERENCES app_user (id) ON DELETE SET NULL;
CREATE INDEX idx_problem_created_by ON problem (created_by, created_at DESC) WHERE created_by IS NOT NULL;
