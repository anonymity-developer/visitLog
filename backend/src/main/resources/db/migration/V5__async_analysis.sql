ALTER TABLE upload_batch ADD COLUMN analysis_revision INT NOT NULL DEFAULT 0;

CREATE TABLE analysis_job (
    id                  BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
    batch_id            BIGINT      NOT NULL,
    revision            INT         NOT NULL,
    status              VARCHAR(20) NOT NULL,
    attempts            INT         NOT NULL DEFAULT 0,
    available_at        DATETIME(6) NOT NULL,
    lease_until         DATETIME(6) NULL,
    lease_token         VARCHAR(36) NULL,
    processed_photos    INT         NOT NULL DEFAULT 0,
    proposed_drafts     INT         NOT NULL DEFAULT 0,
    proposal            TEXT        NULL,
    CONSTRAINT fk_analysis_job_batch FOREIGN KEY (batch_id) REFERENCES upload_batch (id),
    CONSTRAINT uk_analysis_job_revision UNIQUE (batch_id, revision)
);

CREATE INDEX ix_analysis_job_queue ON analysis_job (status, available_at, id);
CREATE INDEX ix_analysis_job_lease ON analysis_job (status, lease_until, id);
