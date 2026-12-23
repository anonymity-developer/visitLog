-- Saved lists (찜 폴더): a user's named, coloured folders of places, visited or not.
CREATE TABLE saved_list (
    id          BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    name        VARCHAR(30)  NOT NULL,
    color       VARCHAR(10)  NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    CONSTRAINT fk_saved_list_user FOREIGN KEY (user_id) REFERENCES app_user (id)
);
CREATE INDEX ix_saved_list_user ON saved_list (user_id, id);

-- A place in a list. Deleting a list removes its entries but keeps the places.
CREATE TABLE saved_list_place (
    list_id     BIGINT       NOT NULL,
    place_id    BIGINT       NOT NULL,
    created_at  DATETIME(6)  NOT NULL,
    PRIMARY KEY (list_id, place_id),
    CONSTRAINT fk_saved_list_place_list FOREIGN KEY (list_id) REFERENCES saved_list (id) ON DELETE CASCADE,
    CONSTRAINT fk_saved_list_place_place FOREIGN KEY (place_id) REFERENCES place (id)
);
CREATE INDEX ix_saved_list_place_place ON saved_list_place (place_id);
