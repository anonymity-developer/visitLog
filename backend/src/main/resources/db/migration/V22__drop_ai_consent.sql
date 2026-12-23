-- AI analysis is part of the service (disclosed in the required terms at onboarding), not a separate opt-in.
ALTER TABLE app_user DROP COLUMN ai_consent;
