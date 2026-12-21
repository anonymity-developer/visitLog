package com.visitlog.api.weather;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class WeatherClientTest {
    @Test
    void validatesTheRequestedLocalDayAndUsesProviderTimezone() throws Exception {
        var body = new ObjectMapper().readTree("""
                {"timezone":"Asia/Seoul","daily":{"time":["2026-05-01"],"weather_code":[2],
                "temperature_2m_min":[12.4],"temperature_2m_max":[19.6]}}
                """);
        var result = WeatherClient.parse(body, LocalDate.of(2026, 5, 1));
        assertThat(result.zone()).isEqualTo("Asia/Seoul");
        assertThat(result.low()).isEqualByComparingTo("12.4");
        assertThatThrownBy(() -> WeatherClient.parse(body, LocalDate.of(2026, 5, 2))).isInstanceOf(IOException.class);
    }
}
