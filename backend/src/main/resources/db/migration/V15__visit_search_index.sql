-- AI search index replaces the fixed keyword list of V14.
-- visit_search_tag: hidden free-form search words the model wrote for a visit (lower-case, at most 10 per visit).
-- visit_search_doc: the model's short scene description and the embedding of the visit's search document
-- (little-endian float32, unit length). embedding_model names the model so vectors of another model are ignored.
DROP TABLE visit_keyword;

-- Every visit is indexed again with the new format; the worker's backfill re-creates the queue rows.
DELETE FROM visit_tagging;

CREATE TABLE visit_search_tag (
    visit_id BIGINT NOT NULL,
    tag VARCHAR(20) NOT NULL,
    PRIMARY KEY (visit_id, tag),
    CONSTRAINT fk_visit_search_tag_visit FOREIGN KEY (visit_id) REFERENCES visit (id) ON DELETE CASCADE
);
CREATE INDEX ix_visit_search_tag_tag ON visit_search_tag (tag, visit_id);

CREATE TABLE visit_search_doc (
    visit_id BIGINT PRIMARY KEY,
    description VARCHAR(200) NULL,
    embedding_model VARCHAR(60) NULL,
    embedding BLOB NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_visit_search_doc_visit FOREIGN KEY (visit_id) REFERENCES visit (id) ON DELETE CASCADE
);
