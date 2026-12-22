package com.visitlog.api.weather;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.visitlog.api.common.Inputs;

@Component
@ConditionalOnProperty(name = {"visitlog.weather.enabled", "visitlog.analysis.worker.enabled"}, havingValue = "true")
class DailyWeather {
    private static final Logger log = LoggerFactory.getLogger(DailyWeather.class);
    private final JdbcClient jdbc;
    private final WeatherClient client;

    DailyWeather(JdbcClient jdbc, WeatherClient client) {
        this.jdbc = jdbc;
        this.client = client;
    }

    private record LocationDay(LocalDate date, BigDecimal latitude, BigDecimal longitude) {
        JdbcClient.StatementSpec bind(JdbcClient.StatementSpec sql) {
            return sql.param("day", date).param("lat", latitude).param("lon", longitude);
        }
    }

    @Scheduled(fixedDelayString = "${visitlog.weather.poll-interval:PT10S}")
    void refresh() {
        jdbc.sql("""
                SELECT v.local_date, ROUND(p.latitude, 2), ROUND(p.longitude, 2)
                FROM (
                    SELECT id, local_date, place_id, user_id, 0 AS priority FROM visit
                    UNION ALL
                    SELECT id, local_date, place_id, user_id, 1 AS priority FROM visit_draft WHERE status = 'OPEN'
                ) v JOIN place p ON p.id = v.place_id AND p.user_id = v.user_id
                LEFT JOIN daily_weather w ON w.local_date = v.local_date
                    AND w.latitude = ROUND(p.latitude, 2) AND w.longitude = ROUND(p.longitude, 2)
                WHERE v.local_date BETWEEN :first AND :last AND p.latitude IS NOT NULL AND p.longitude IS NOT NULL
                    AND (w.local_date IS NULL OR w.next_attempt_at <= :now)
                ORDER BY v.priority, v.local_date DESC, v.id DESC LIMIT 1
                """).param("now", Inputs.nowUtc()).param("first", LocalDate.of(1940, 1, 1))
                .param("last", LocalDate.now(ZoneOffset.UTC).plusDays(1))
                .query((rs, row) -> new LocationDay(rs.getObject(1, LocalDate.class), rs.getBigDecimal(2),
                        rs.getBigDecimal(3))).optional().ifPresent(this::lookup);
    }

    private void lookup(LocationDay key) {
        String token = UUID.randomUUID().toString();
        if (!claim(key, token)) {
            return;
        }
        try {
            WeatherClient.Conditions conditions = client.fetch(key.date(), key.latitude(), key.longitude());
            var now = Inputs.nowUtc();
            key.bind(jdbc.sql("""
                    UPDATE daily_weather SET weather_code = :code, low_c = :low, high_c = :high, time_zone = :zone,
                        provisional = :provisional, fetched_at = :now, next_attempt_at = :next, claim_token = NULL
                    WHERE local_date = :day AND latitude = :lat AND longitude = :lon AND claim_token = :token
                    """)).param("code", conditions.code()).param("low", conditions.low()).param("high", conditions.high())
                    .param("zone", conditions.zone()).param("provisional", conditions.provisional())
                    .param("now", now).param("next", conditions.provisional() ? now.plusHours(3) : now.plusYears(10))
                    .param("token", token).update();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | java.time.DateTimeException e) {
            key.bind(jdbc.sql("""
                    UPDATE daily_weather SET next_attempt_at = :retry, claim_token = NULL
                    WHERE local_date = :day AND latitude = :lat AND longitude = :lon AND claim_token = :token
                    """)).param("retry", Inputs.nowUtc().plusHours(2)).param("token", token).update();
            log.warn("Daily weather lookup failed ({})", e.getClass().getSimpleName());
        }
    }

    private boolean claim(LocationDay key, String token) {
        var now = Inputs.nowUtc();
        int updated = key.bind(jdbc.sql("""
                UPDATE daily_weather SET next_attempt_at = :lease, claim_token = :token
                WHERE local_date = :day AND latitude = :lat AND longitude = :lon AND next_attempt_at <= :now
                """)).param("lease", now.plusMinutes(1)).param("token", token).param("now", now).update();
        if (updated != 0) {
            return true;
        }
        try {
            key.bind(jdbc.sql("""
                    INSERT INTO daily_weather (local_date, latitude, longitude, next_attempt_at, claim_token)
                    VALUES (:day, :lat, :lon, :lease, :token)
                    """)).param("lease", now.plusMinutes(1)).param("token", token).update();
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }
}
