package com.visitlog.api.place;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.common.ApiException;

@Component
public class KakaoPlaceClient {
    private static final Logger log = LoggerFactory.getLogger(KakaoPlaceClient.class);
    private final RestClient client;
    private final boolean enabled;

    public KakaoPlaceClient(@Value("${visitlog.place.kakao.api-key:}") String key,
                            @Value("${visitlog.place.kakao.base-url:https://dapi.kakao.com}") String baseUrl) {
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(4));
        String trimmed = key.strip();
        // A stray character (e.g. from an IME) would make the HTTP client throw with the full header
        // value in the message, which ends up in error logs. Reject it up front without echoing the key.
        boolean wellFormed = trimmed.matches("[!-~]+"); // printable ASCII, no spaces
        if (!trimmed.isEmpty() && !wellFormed) {
            log.warn("Kakao REST API key contains characters outside printable ASCII; place search is disabled.");
        }
        enabled = wellFormed;
        var builder = RestClient.builder().baseUrl(baseUrl).requestFactory(factory);
        client = (enabled ? builder.defaultHeader("Authorization", "KakaoAK " + trimmed) : builder).build();
    }

    public boolean enabled() {
        return enabled;
    }

    public List<Candidate> keyword(String query, Coordinates center) {
        return search("keyword", query, center);
    }

    List<Candidate> address(String query) {
        return search("address", query, null);
    }

    List<Candidate> nearby(String category, Coordinates center) {
        return search("category", category, center);
    }

    private List<Candidate> search(String type, String query, Coordinates center) {
        if (!enabled) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PLACE_SEARCH_DISABLED",
                    "장소 검색 연결이 꺼져 있어요. 기존 장소를 고르거나 직접 입력할 수 있어요.", null);
        }
        JsonNode response;
        try {
            response = client.get().uri(uri -> {
                var request = uri.path("/v2/local/search/" + type + ".json").queryParam("size", 10)
                        .queryParam(type.equals("category") ? "category_group_code" : "query", "{query}");
                if (center != null) {
                    request.queryParam("x", center.longitude()).queryParam("y", center.latitude())
                            .queryParam("radius", 1500);
                    if (type.equals("category")) request.queryParam("sort", "distance");
                }
                return request.build(query);
            }).retrieve().body(JsonNode.class);
        } catch (RestClientResponseException error) {
            if (error.getStatusCode().value() == 429) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "PLACE_RATE_LIMITED",
                        "장소 검색 요청이 몰렸어요. 잠시 후 다시 시도해 주세요.", null);
            }
            throw unavailable();
        } catch (RestClientException error) {
            throw unavailable();
        }
        if (response == null || !response.path("documents").isArray()) throw unavailable();
        List<Candidate> results = new ArrayList<>();
        for (JsonNode item : response.path("documents")) {
            Candidate candidate = candidate(item, type.equals("address"));
            if (candidate != null) results.add(candidate);
        }
        return List.copyOf(results);
    }

    private Candidate candidate(JsonNode item, boolean addressSearch) {
        var latitude = number(item, "y");
        var longitude = number(item, "x");
        if (latitude == null || longitude == null || Math.abs(latitude) > 90 || Math.abs(longitude) > 180) {
            return null;
        }
        String address = item.path("road_address_name").asText("");
        if (address.isBlank()) address = item.path("road_address").path("address_name").asText("");
        if (address.isBlank()) address = item.path("address_name").asText("");
        String name = addressSearch ? address : item.path("place_name").asText("");
        if (name.isBlank()) return null;
        String id = addressSearch ? null : item.path("id").asText("");
        if (!addressSearch && (id == null || !id.matches("[0-9]{1,30}"))) return null;
        String category = item.path("category_name").asText("");
        String groupCode = item.path("category_group_code").asText("");
        Double distance = number(item, "distance");
        return new Candidate(id, name, address, category.isBlank() ? null : category,
                groupCode.matches("[A-Z0-9]{2,10}") ? groupCode : null, latitude, longitude,
                distance == null || distance < 0 || distance > Integer.MAX_VALUE ? null : distance.intValue(),
                providerUrl(id));
    }

    private static Double number(JsonNode item, String field) {
        String text = item.path(field).asText("");
        try {
            double value = Double.parseDouble(text);
            return Double.isFinite(value) ? value : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    static String providerUrl(String id) {
        return id != null && id.matches("[0-9]{1,30}") ? "https://place.map.kakao.com/" + id : null;
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "PLACE_SEARCH_UNAVAILABLE",
                "카카오맵에서 결과를 불러오지 못했어요. 다시 시도하거나 장소를 직접 입력해 주세요.", null);
    }

    public record Coordinates(double latitude, double longitude) {}

    /** {@code category} is Kakao's category path, {@code categoryCode} its group code (null when it has none). */
    public record Candidate(String providerPlaceId, String name, String address, String category, String categoryCode,
                            double latitude, double longitude, Integer distanceMeters, String providerUrl) {}
}
