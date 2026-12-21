-- Editing and deleting confirmed visits.
-- version: optimistic locking for PATCH/DELETE; existing visits start at 0.
-- local_date: NULL means the visit date is unknown. Existing dates are unchanged.
-- Portable between MySQL 8.4 and H2 (MODE=MySQL) used in tests.

ALTER TABLE visit ADD COLUMN version INT NOT NULL DEFAULT 0;
ALTER TABLE visit MODIFY COLUMN local_date DATE NULL;
