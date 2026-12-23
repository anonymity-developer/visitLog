-- Kakao place category, stored as Kakao gives it: the group code (e.g. FD6, CE7) and the category path
-- (e.g. "음식점 > 한식 > 육류,고기"). Both NULL means not checked yet; an empty code means checked but
-- Kakao has no group for the place. Pins entered by hand stay NULL.
ALTER TABLE place ADD COLUMN category_code VARCHAR(10) NULL;
ALTER TABLE place ADD COLUMN category_name VARCHAR(200) NULL;
