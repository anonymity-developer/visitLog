package com.visitlog.api.ratings;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;

@RestController
class GoogleRatingsController {
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final URI endpoint;
    private final String key;
    private final boolean enabled;

    GoogleRatingsController(JdbcClient jdbc, ObjectMapper json,
                            @Value("${visitlog.ratings.enabled:false}") boolean enabled,
                            @Value("${visitlog.ratings.google-api-key:}") String key,
                            @Value("${visitlog.ratings.endpoint:https://places.googleapis.com/v1/places:searchText}") URI endpoint) {
        this.jdbc = jdbc;
        this.json = json;
        this.enabled = enabled;
        this.key = key;
        this.endpoint = endpoint;
    }

    record OwnedPlace(String name, Double lat, Double lon) {
    }

    record Rating(double rating, int count, String sourceUrl) {
    }

    @GetMapping("/api/v1/places/external-ratings/capabilities")
    Map<String, Boolean> capabilities(CurrentUser user) {
        return Map.of("googleMaps", enabled && !key.isBlank());
    }

    @GetMapping("/api/v1/places/{id}/external-rating")
    ResponseEntity<Rating> rating(CurrentUser user, @PathVariable("id") long id)
            throws InterruptedException {
        var place = jdbc.sql("""
                SELECT name, latitude, longitude FROM place WHERE id = :id AND user_id = :u
                """).param("id", id).param("u", user.id()).query((rs, row) -> new OwnedPlace(
                        rs.getString(1), rs.getObject(2, Double.class), rs.getObject(3, Double.class)))
                .optional().orElseThrow(ApiException::notFound);
        if (!enabled || key.isBlank() || place.lat() == null || place.lon() == null) {
            return ResponseEntity.noContent().build();
        }

        var circle = Map.of("center", Map.of("latitude", place.lat(), "longitude", place.lon()), "radius", 150.0);
        var search = Map.of("textQuery", place.name(), "languageCode", "ko", "pageSize", 5,
                "locationBias", Map.of("circle", circle));
        try {
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(6))
                    .header("X-Goog-Api-Key", key)
                    .header("X-Goog-FieldMask", "nextPageToken,places.id,places.displayName,places.location,places.rating,places.userRatingCount")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(search))).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw unavailable();
            }
            return uniqueMatch(place, json.readTree(response.body())).map(ResponseEntity::ok)
                    .orElseGet(() -> ResponseEntity.noContent().build());
        } catch (IOException | IllegalArgumentException e) {
            throw unavailable();
        }
    }

    static Optional<Rating> uniqueMatch(OwnedPlace place, JsonNode body) {
        String name = normalized(place.name());
        if (body == null || name.isEmpty() || body.path("nextPageToken").isTextual()) {
            return Optional.empty();
        }
        JsonNode match = null;
        for (JsonNode item : body.path("places")) {
            var location = item.path("location");
            JsonNode lat = location.path("latitude");
            JsonNode lon = location.path("longitude");
            if (lat.isNumber() && lon.isNumber()
                    && name.equals(normalized(item.path("displayName").path("text").asText()))
                    && distance(place, lat.asDouble(), lon.asDouble()) <= 50) {
                if (match != null) {
                    return Optional.empty();
                }
                match = item;
            }
        }
        if (match == null) {
            return Optional.empty();
        }
        double stars = match.path("rating").asDouble(0);
        int count = match.path("userRatingCount").asInt(0);
        String placeId = match.path("id").asText("");
        if (stars < 1 || stars > 5 || count < 1 || placeId.isBlank()) {
            return Optional.empty();
        }
        String url = "https://www.google.com/maps/search/?api=1&query="
                + URLEncoder.encode(place.name(), StandardCharsets.UTF_8) + "&query_place_id="
                + URLEncoder.encode(placeId, StandardCharsets.UTF_8);
        return Optional.of(new Rating(stars, count, url));
    }

    private static String normalized(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{P}]", "");
    }

    private static double distance(OwnedPlace place, double lat, double lon) {
        double north = Math.toRadians(lat - place.lat());
        double east = Math.toRadians(lon - place.lon()) * Math.cos(Math.toRadians(place.lat()));
        return 6_371_000 * Math.hypot(north, east);
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "EXTERNAL_RATING_UNAVAILABLE",
                "외부 장소 평점을 불러오지 못했습니다.", null);
    }
}
