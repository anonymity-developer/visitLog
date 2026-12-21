CREATE TABLE daily_weather (
    local_date DATE NOT NULL,
    latitude DECIMAL(9,6) NOT NULL,
    longitude DECIMAL(9,6) NOT NULL,
    next_attempt_at DATETIME(6) NOT NULL,
    claim_token VARCHAR(36) NULL,
    weather_code SMALLINT NULL,
    low_c DECIMAL(5,1) NULL,
    high_c DECIMAL(5,1) NULL,
    time_zone VARCHAR(80) NULL,
    provisional BOOLEAN NULL,
    fetched_at DATETIME(6) NULL,
    PRIMARY KEY (local_date, latitude, longitude)
);
