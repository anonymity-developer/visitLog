-- Automatic visit drafts from EXIF capture time and GPS.
-- Portable between MySQL 8.4 and H2 (MODE=MySQL) used in tests.

-- EXIF values as recorded by the camera. NULL means missing or unreadable, never guessed.
-- taken_at is the local wall-clock time without conversion; taken_offset is '+09:00' style or NULL (unknown).
ALTER TABLE photo ADD COLUMN taken_at DATETIME(0) NULL;
ALTER TABLE photo ADD COLUMN taken_offset VARCHAR(6) NULL;
ALTER TABLE photo ADD COLUMN latitude DECIMAL(9, 6) NULL;
ALTER TABLE photo ADD COLUMN longitude DECIMAL(9, 6) NULL;

-- How the draft was created (AUTO | REVIEW | MANUAL) and the limits in effect at that time.
-- Existing drafts become MANUAL; existing photos are not analyzed again.
ALTER TABLE visit_draft ADD COLUMN group_kind VARCHAR(20) NOT NULL DEFAULT 'MANUAL';
-- NO_GPS | NO_TIME, only for REVIEW.
ALTER TABLE visit_draft ADD COLUMN review_reason VARCHAR(20) NULL;
ALTER TABLE visit_draft ADD COLUMN group_gap_minutes INT NULL;
ALTER TABLE visit_draft ADD COLUMN group_radius_meters INT NULL;
-- TRUE once photos were moved in or out after the draft was created.
ALTER TABLE visit_draft ADD COLUMN group_edited BOOLEAN NOT NULL DEFAULT FALSE;
