-- First-login onboarding: nickname, required terms and optional AI analysis consent.
-- ai_consent gates every model call with the user's data (visit indexing, search interpretation, journal drafts).
ALTER TABLE app_user ADD COLUMN terms_agreed_at DATETIME(6) NULL;
ALTER TABLE app_user ADD COLUMN ai_consent BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE app_user ADD COLUMN onboarded_at DATETIME(6) NULL;

-- Demo users (no login provider) keep today's behavior: already onboarded, AI on.
UPDATE app_user SET terms_agreed_at = created_at, ai_consent = TRUE, onboarded_at = created_at WHERE provider IS NULL;
