ALTER TABLE upload_batch ADD COLUMN image_analysis BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE photo_image_hint (
    photo_id BIGINT PRIMARY KEY,
    place_name VARCHAR(120) NULL,
    category VARCHAR(16) NOT NULL,
    CONSTRAINT fk_image_hint_photo FOREIGN KEY (photo_id) REFERENCES photo(id) ON DELETE CASCADE
);
