-- VisitLog phase 1: manual visit cycle (upload -> draft -> confirm -> timeline/map).
-- Portable between MySQL 8.4 and H2 (MODE=MySQL) used in tests.

CREATE TABLE app_user (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    handle      VARCHAR(40)  NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    CONSTRAINT uk_app_user_handle UNIQUE (handle)
);

CREATE TABLE upload_batch (
    id               BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id          BIGINT       NOT NULL,
    idempotency_key  VARCHAR(100) NOT NULL,
    request_hash     CHAR(64)     NOT NULL,
    status           VARCHAR(20)  NOT NULL,
    created_at       DATETIME(6)  NOT NULL,
    CONSTRAINT fk_upload_batch_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT uk_upload_batch_idem UNIQUE (user_id, idempotency_key)
);

CREATE TABLE photo (
    id             BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id        BIGINT       NOT NULL,
    batch_id       BIGINT       NOT NULL,
    storage_key    VARCHAR(200) NOT NULL,
    thumbnail_key  VARCHAR(200) NOT NULL,
    original_name  VARCHAR(255) NOT NULL,
    mime_type      VARCHAR(50)  NOT NULL,
    size_bytes     BIGINT       NOT NULL,
    width          INT          NOT NULL,
    height         INT          NOT NULL,
    upload_order   INT          NOT NULL,
    created_at     DATETIME(6)  NOT NULL,
    CONSTRAINT fk_photo_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT fk_photo_batch FOREIGN KEY (batch_id) REFERENCES upload_batch (id)
);
CREATE INDEX ix_photo_batch ON photo (batch_id, upload_order);

CREATE TABLE place (
    id                 BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id            BIGINT        NOT NULL,
    name               VARCHAR(100)  NOT NULL,
    latitude           DECIMAL(9, 6) NULL,
    longitude          DECIMAL(9, 6) NULL,
    provider           VARCHAR(20)   NULL,
    provider_place_id  VARCHAR(100)  NULL,
    created_at         DATETIME(6)   NOT NULL,
    CONSTRAINT fk_place_user FOREIGN KEY (user_id) REFERENCES app_user (id)
);
CREATE INDEX ix_place_user ON place (user_id, name);

CREATE TABLE visit_draft (
    id          BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT        NOT NULL,
    batch_id    BIGINT        NOT NULL,
    version     INT           NOT NULL,
    status      VARCHAR(20)   NOT NULL,
    local_date  DATE          NULL,
    local_time  TIME          NULL,
    place_id    BIGINT        NULL,
    companion   VARCHAR(100)  NULL,
    note        VARCHAR(1000) NULL,
    created_at  DATETIME(6)   NOT NULL,
    updated_at  DATETIME(6)   NOT NULL,
    CONSTRAINT fk_draft_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT fk_draft_batch FOREIGN KEY (batch_id) REFERENCES upload_batch (id),
    CONSTRAINT fk_draft_place FOREIGN KEY (place_id) REFERENCES place (id)
);
CREATE INDEX ix_draft_batch ON visit_draft (batch_id, id);

-- A photo belongs to at most one draft.
CREATE TABLE draft_photo (
    photo_id       BIGINT NOT NULL PRIMARY KEY,
    draft_id       BIGINT NOT NULL,
    display_order  INT    NOT NULL,
    CONSTRAINT fk_draft_photo_draft FOREIGN KEY (draft_id) REFERENCES visit_draft (id),
    CONSTRAINT fk_draft_photo_photo FOREIGN KEY (photo_id) REFERENCES photo (id)
);
CREATE INDEX ix_draft_photo_draft ON draft_photo (draft_id, display_order);

CREATE TABLE visit (
    id               BIGINT        NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id          BIGINT        NOT NULL,
    source_draft_id  BIGINT        NOT NULL,
    place_id         BIGINT        NULL,
    local_date       DATE          NOT NULL,
    local_time       TIME          NULL,
    companion        VARCHAR(100)  NULL,
    note             VARCHAR(1000) NULL,
    created_at       DATETIME(6)   NOT NULL,
    CONSTRAINT fk_visit_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT fk_visit_draft FOREIGN KEY (source_draft_id) REFERENCES visit_draft (id),
    CONSTRAINT fk_visit_place FOREIGN KEY (place_id) REFERENCES place (id),
    CONSTRAINT uk_visit_source_draft UNIQUE (source_draft_id)
);
CREATE INDEX ix_visit_user_date ON visit (user_id, local_date, local_time, id);
CREATE INDEX ix_visit_user_place ON visit (user_id, place_id, local_date, id);

-- The same original photo can be confirmed into only one visit.
CREATE TABLE visit_photo (
    photo_id       BIGINT NOT NULL PRIMARY KEY,
    visit_id       BIGINT NOT NULL,
    display_order  INT    NOT NULL,
    CONSTRAINT fk_visit_photo_visit FOREIGN KEY (visit_id) REFERENCES visit (id),
    CONSTRAINT fk_visit_photo_photo FOREIGN KEY (photo_id) REFERENCES photo (id)
);
CREATE INDEX ix_visit_photo_visit ON visit_photo (visit_id, display_order);
