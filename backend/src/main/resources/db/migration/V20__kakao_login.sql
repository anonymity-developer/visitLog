-- Kakao login. A Kakao member is an app_user with provider = 'KAKAO' and the Kakao member id; demo users
-- (V2) keep NULL provider columns. Kakao access tokens are not stored.
ALTER TABLE app_user ADD COLUMN provider VARCHAR(20) NULL;
ALTER TABLE app_user ADD COLUMN provider_user_id VARCHAR(64) NULL;
ALTER TABLE app_user ADD COLUMN nickname VARCHAR(100) NULL;
ALTER TABLE app_user ADD COLUMN profile_image_url VARCHAR(500) NULL;
ALTER TABLE app_user ADD CONSTRAINT uk_app_user_provider UNIQUE (provider, provider_user_id);

-- Login sessions. Only the SHA-256 of the random cookie token is stored, so a database leak does not reveal
-- usable session cookies. Logout deletes the row; expired rows are ignored and removed on later logins.
CREATE TABLE user_session (
    token_hash CHAR(64) NOT NULL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_user_session_user FOREIGN KEY (user_id) REFERENCES app_user (id) ON DELETE CASCADE
);
CREATE INDEX ix_user_session_user ON user_session (user_id);
CREATE INDEX ix_user_session_expires ON user_session (expires_at);
