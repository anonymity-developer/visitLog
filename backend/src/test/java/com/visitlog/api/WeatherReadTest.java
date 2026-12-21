package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class WeatherReadTest extends ApiTestSupport {
    @Test
    void onlyReturnsWeatherForOwnedVisitsAtTheirCurrentPlaceAndLocalDate() throws Exception {
        long place = createPlace(USER_A, "날씨 장소", 37.56741, 126.97891).get("id").asLong();
        long visit = confirmedVisit(USER_A, "weather-sample", 1, "2026-05-01", null, place).get("id").asLong();
        jdbc.sql("""
                INSERT INTO daily_weather (local_date, latitude, longitude, next_attempt_at, weather_code,
                    low_c, high_c, time_zone, provisional, fetched_at)
                VALUES (:d, 37.57, 126.98, CURRENT_TIMESTAMP, 2, 12.3, 19.5, 'Asia/Seoul', FALSE, CURRENT_TIMESTAMP)
                """).param("d", LocalDate.of(2026, 5, 1)).update();

        String path = "/api/v1/visits/weather?visitIds=" + visit;
        assertThat(json(getAs(USER_A, path).andExpect(status().isOk())).path(Long.toString(visit)).path("code").asInt())
                .isEqualTo(2);
        assertThat(json(getAs(USER_B, path).andExpect(status().isOk())).isEmpty()).isTrue();
        patchJson(USER_A, "/api/v1/visits/" + visit, draftEdit(0, "2026-05-02", null, place, null, null))
                .andExpect(status().isOk());
        assertThat(json(getAs(USER_A, path).andExpect(status().isOk())).isEmpty()).isTrue();
    }
}
