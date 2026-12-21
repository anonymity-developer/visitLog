package com.visitlog.api.weather;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@Component
class WeatherClient {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json;
    private final String forecastUrl;
    private final String archiveUrl;

    WeatherClient(ObjectMapper json,
                  @Value("${visitlog.weather.forecast-url:https://api.open-meteo.com/v1/forecast}") String forecastUrl,
                  @Value("${visitlog.weather.archive-url:https://archive-api.open-meteo.com/v1/archive}") String archiveUrl) {
        this.json = json;
        this.forecastUrl = forecastUrl;
        this.archiveUrl = archiveUrl;
    }

    record Conditions(int code, BigDecimal low, BigDecimal high, String zone, boolean provisional) {
    }

    Conditions fetch(LocalDate date, BigDecimal latitude, BigDecimal longitude)
            throws IOException, InterruptedException {
        boolean recent = !date.isBefore(LocalDate.now(ZoneOffset.UTC).minusDays(7));
        URI uri = UriComponentsBuilder.fromUriString(recent ? forecastUrl : archiveUrl)
                .queryParam("latitude", latitude.toPlainString()).queryParam("longitude", longitude.toPlainString())
                .queryParam("start_date", date).queryParam("end_date", date).queryParam("timezone", "auto")
                .queryParam("daily", "weather_code,temperature_2m_min,temperature_2m_max").build().toUri();
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(6)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Weather provider returned HTTP " + response.statusCode());
        }
        return parse(json.readTree(response.body()), date);
    }

    static Conditions parse(JsonNode body, LocalDate date) throws IOException {
        if (body == null || !body.isObject()) {
            throw new IOException("Missing daily weather");
        }
        JsonNode daily = body.path("daily");
        JsonNode code = daily.path("weather_code").path(0);
        JsonNode low = daily.path("temperature_2m_min").path(0);
        JsonNode high = daily.path("temperature_2m_max").path(0);
        String zone = body.path("timezone").asText("");
        if (!date.toString().equals(daily.path("time").path(0).asText()) || zone.length() > 80
                || !code.isIntegralNumber() || code.asInt() < 0 || code.asInt() > 99
                || !low.isNumber() || !high.isNumber()
                || low.asDouble() < -150 || high.asDouble() > 100 || low.asDouble() > high.asDouble()) {
            throw new IOException("Incomplete daily weather");
        }
        boolean provisional = !date.isBefore(LocalDate.now(ZoneId.of(zone)));
        return new Conditions(code.asInt(), low.decimalValue(), high.decimalValue(), zone, provisional);
    }
}
