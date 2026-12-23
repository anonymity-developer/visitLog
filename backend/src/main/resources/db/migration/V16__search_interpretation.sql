-- AI interpretation of a search text, kept so the same text always searches the same way and the model is asked
-- once. query_key is the trimmed, lower-cased text (at most 50 characters). No user id: the row is shared by
-- everyone who searches the same text and is never shown. terms is a JSON array of related terms from
-- terms_model; embedding is the unit query vector (little-endian float32) from embedding_model. A part is NULL
-- until it was answered successfully, and is asked again when the configured model changes.
CREATE TABLE search_interpretation (
    query_key VARCHAR(50) PRIMARY KEY,
    terms VARCHAR(1000) NULL,
    terms_model VARCHAR(60) NULL,
    embedding BLOB NULL,
    embedding_model VARCHAR(60) NULL,
    updated_at DATETIME(6) NOT NULL
);
