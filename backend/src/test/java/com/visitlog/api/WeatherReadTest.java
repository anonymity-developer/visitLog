package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class WeatherReadTest extends ApiTestSupport {
    @Test
    void draftWeatherOnlyUsesTheOwnersSavedLocationAndDate() throws Exception {
        long place = createPlace(USER_A, "합성 날씨 장소", 37.56741, 126.97891).get("id").asLong();
        long draftId = upload(USER_A, "draft-weather", jpegs("weather-", 1)).get("draftIds").get(0).asLong();
        String draft = "/api/v1/drafts/" + draftId;
        jdbc.sql("""
                INSERT INTO daily_weather (local_date, latitude, longitude, next_attempt_at, weather_code,
                    low_c, high_c, time_zone, provisional, fetched_at)
                VALUES (:d, 37.57, 126.98, CURRENT_TIMESTAMP, 2, 12, 20, 'Asia/Seoul', FALSE, CURRENT_TIMESTAMP)
                """).param("d", LocalDate.of(2026, 4, 17)).update();

        getAs(USER_A, draft + "/weather").andExpect(status().isNoContent());
        patchJson(USER_A, draft, draftEdit(0, "2026-04-17", null, place, null, null)).andExpect(status().isOk());
        assertThat(json(getAs(USER_A, draft + "/weather").andExpect(status().isOk())).path("code").asInt())
                .isEqualTo(2);
        getAs(USER_B, draft + "/weather").andExpect(status().isNotFound());
        patchJson(USER_A, draft, draftEdit(1, "2026-04-18", null, place, null, null)).andExpect(status().isOk());
        getAs(USER_A, draft + "/weather").andExpect(status().isNoContent());
    }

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

    @Test
    void sameDayVisitsShareAnAreaOnlyWhenTheirLocationsShareWeather() throws Exception {
        String date = "2026-06-01";
        long seoul = createPlace(USER_A, "합성 서울 방문지", 37.56741, 126.97891).get("id").asLong();
        long nearby = createPlace(USER_A, "합성 인근 방문지", 37.5691, 126.9801).get("id").asLong();
        long busan = createPlace(USER_A, "합성 부산 방문지", 35.1851, 129.071).get("id").asLong();
        long first = confirmedVisit(USER_A, "weather-seoul", 1, date, null, seoul).get("id").asLong();
        long second = confirmedVisit(USER_A, "weather-nearby", 1, date, null, nearby).get("id").asLong();
        long third = confirmedVisit(USER_A, "weather-busan", 1, date, null, busan).get("id").asLong();
        jdbc.sql("""
                INSERT INTO daily_weather (local_date, latitude, longitude, next_attempt_at, weather_code,
                    low_c, high_c, time_zone, provisional, fetched_at)
                VALUES (:d, 37.57, 126.98, CURRENT_TIMESTAMP, 0, 12, 22, 'Asia/Seoul', FALSE, CURRENT_TIMESTAMP),
                       (:d, 35.19, 129.07, CURRENT_TIMESTAMP, 61, 14, 20, 'Asia/Seoul', FALSE, CURRENT_TIMESTAMP)
                """).param("d", LocalDate.parse(date)).update();

        var weather = json(getAs(USER_A, "/api/v1/visits/weather?visitIds=" + first + "," + second + "," + third)
                .andExpect(status().isOk()));
        assertThat(weather.size()).isEqualTo(3);
        assertThat(weather.path(Long.toString(first)).path("areaKey").asText())
                .isNotEmpty().isEqualTo(weather.path(Long.toString(second)).path("areaKey").asText())
                .isNotEqualTo(weather.path(Long.toString(third)).path("areaKey").asText());
        assertThat(weather.path(Long.toString(third)).path("code").asInt()).isEqualTo(61);
    }
}
