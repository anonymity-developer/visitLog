-- Address shown under a saved place's name. Filled from the user-confirmed search result; NULL for pins entered by hand.
ALTER TABLE place ADD COLUMN address VARCHAR(200) NULL;
