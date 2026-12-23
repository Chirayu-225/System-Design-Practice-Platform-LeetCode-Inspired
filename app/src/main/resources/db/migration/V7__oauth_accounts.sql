-- V7: people sign in with Google or GitHub. Passwords remain for admins only.
-- Existing rows are kept as they are; accounts made by the old password sign-up have no email.

ALTER TABLE app_user ALTER COLUMN password_hash DROP NOT NULL;

-- The verified address from the provider, stored in lower case.
ALTER TABLE app_user ADD COLUMN email VARCHAR(254);
CREATE UNIQUE INDEX uq_app_user_email ON app_user (lower(email)) WHERE email IS NOT NULL;

-- Admins sign in with a password and are never reachable through a provider: every provider account has
-- an email, so an admin without one can't be linked, and a provider account can't be promoted.
ALTER TABLE app_user ADD CONSTRAINT ck_app_user_admin
    CHECK (role <> 'ADMIN' OR (password_hash IS NOT NULL AND email IS NULL));

-- One row per provider account. subject is the provider's permanent id (never the email or login, which change).
CREATE TABLE user_identity (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id    BIGINT       NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    provider   VARCHAR(16)  NOT NULL CHECK (provider IN ('GOOGLE', 'GITHUB')),
    subject    VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_user_identity UNIQUE (provider, subject)
);
CREATE INDEX idx_user_identity_user ON user_identity (user_id);
