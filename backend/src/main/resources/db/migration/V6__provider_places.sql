-- Provider identity is reused for the same user. Personal names and coordinates are entered separately.
ALTER TABLE place ADD CONSTRAINT uk_place_user_provider UNIQUE (user_id, provider, provider_place_id);
