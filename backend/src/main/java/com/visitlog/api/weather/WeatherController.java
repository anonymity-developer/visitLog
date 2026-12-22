package com.visitlog.api.weather;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;

@RestController
class WeatherController {
    private final JdbcClient jdbc;
    private final boolean enabled;

    WeatherController(JdbcClient jdbc, @Value("${visitlog.weather.enabled:false}") boolean enabled) {
        this.jdbc = jdbc;
        this.enabled = enabled;
    }

    record Weather(int code, BigDecimal lowC, BigDecimal highC, String timeZone, boolean provisional,
                   String areaKey) {
    }

    @GetMapping("/api/v1/visits/weather/capabilities")
    Map<String, Boolean> capabilities(CurrentUser user) {
        return Map.of("weatherLookup", enabled);
    }

    @GetMapping("/api/v1/visits/weather")
    Map<Long, Weather> weather(CurrentUser user, @RequestParam List<Long> visitIds) {
        if (visitIds.isEmpty() || visitIds.size() > 50 || visitIds.stream().anyMatch(id -> id == null || id < 1)) {
            throw ApiException.validation("방문 ID는 1개부터 50개까지 요청할 수 있습니다.");
        }
        Map<Long, Weather> result = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT v.id, w.weather_code, w.low_c, w.high_c, w.time_zone, w.provisional, w.latitude, w.longitude
                FROM visit v JOIN place p ON p.id = v.place_id AND p.user_id = v.user_id
                JOIN daily_weather w ON w.local_date = v.local_date
                    AND w.latitude = ROUND(p.latitude, 2) AND w.longitude = ROUND(p.longitude, 2)
                WHERE v.user_id = :u AND v.id IN (:ids) AND w.fetched_at IS NOT NULL
                """).param("u", user.id()).param("ids", visitIds).query(rs -> {
                    while (rs.next()) {
                        result.put(rs.getLong(1), new Weather(rs.getInt(2), rs.getBigDecimal(3), rs.getBigDecimal(4),
                                rs.getString(5), rs.getBoolean(6),
                                rs.getBigDecimal(7).stripTrailingZeros().toPlainString() + ","
                                        + rs.getBigDecimal(8).stripTrailingZeros().toPlainString()));
                    }
                    return result;
                });
        return result;
    }
}
