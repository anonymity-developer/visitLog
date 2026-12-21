ALTER TABLE visit_draft ADD COLUMN rating INT;
ALTER TABLE visit_draft ADD CONSTRAINT chk_draft_rating CHECK (rating BETWEEN 1 AND 5);
ALTER TABLE visit ADD COLUMN rating INT;
ALTER TABLE visit ADD CONSTRAINT chk_visit_rating CHECK (rating BETWEEN 1 AND 5);

CREATE TABLE day_journal (
    user_id     BIGINT       NOT NULL,
    local_date  DATE         NOT NULL,
    version     INT          NOT NULL DEFAULT 0,
    title       VARCHAR(100) NULL,
    body        VARCHAR(4000) NULL,
    mood        VARCHAR(20)  NULL,
    updated_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (user_id, local_date),
    CONSTRAINT fk_day_journal_user FOREIGN KEY (user_id) REFERENCES app_user (id)
);
