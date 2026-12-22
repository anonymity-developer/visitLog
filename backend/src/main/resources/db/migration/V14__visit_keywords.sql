-- Fixed keywords per confirmed visit (at most 3). source = 'AI' from photo classification or 'USER' when edited.
CREATE TABLE visit_keyword (
    visit_id BIGINT NOT NULL,
    keyword VARCHAR(20) NOT NULL,
    source VARCHAR(8) NOT NULL,
    PRIMARY KEY (visit_id, keyword),
    CONSTRAINT fk_visit_keyword_visit FOREIGN KEY (visit_id) REFERENCES visit (id) ON DELETE CASCADE
);
CREATE INDEX ix_visit_keyword_keyword ON visit_keyword (keyword, visit_id);

-- Classification queue, one row per visit. status: QUEUED, DONE, FAILED, SKIPPED.
CREATE TABLE visit_tagging (
    visit_id BIGINT PRIMARY KEY,
    status VARCHAR(10) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6) NOT NULL,
    claim_token VARCHAR(36) NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_visit_tagging_visit FOREIGN KEY (visit_id) REFERENCES visit (id) ON DELETE CASCADE
);
CREATE INDEX ix_visit_tagging_due ON visit_tagging (status, next_attempt_at);
