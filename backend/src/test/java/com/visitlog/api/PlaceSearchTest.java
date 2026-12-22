package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.sun.net.httpserver.HttpServer;

class PlaceSearchTest extends ApiTestSupport {
    private static final HttpServer SERVER = mockServer();
    private static final AtomicInteger UPSTREAM_STATUS = new AtomicInteger(200);
    private static final AtomicReference<String> UPSTREAM_REQUEST = new AtomicReference<>();
    private static final String POI = """
            {"documents":[{"id":"12345","place_name":"합성 카페","road_address_name":"샘플로 5",
            "category_name":"음식점 > 카페","x":"127.001","y":"37.001","distance":"97"}]}
            """;
    private static final String ADDRESS = """
            {"documents":[{"address_name":"합성 주소","x":"127.002","y":"37.002"}]}
            """;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("visitlog.place.kakao.api-key", () -> "synthetic-key");
        registry.add("visitlog.place.kakao.base-url", () -> "http://127.0.0.1:" + SERVER.getAddress().getPort());
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop(0);
    }

    private static HttpServer mockServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v2/local/search/", exchange -> {
                try (exchange) {
                    UPSTREAM_REQUEST.set(exchange.getRequestURI().toString() + " | "
                            + exchange.getRequestHeaders().getFirst("Authorization"));
                    int code = UPSTREAM_STATUS.get();
                    boolean address = exchange.getRequestURI().getPath().endsWith("/address.json");
                    byte[] body = (address ? ADDRESS : POI).getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(code, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    @Test
    void searchesKeywordsAndAddressesAndKeepsResultsTransient() throws Exception {
        var keyword = json(mvc.perform(as(USER_A, get("/api/v1/places/search")
                        .param("mode", "keyword").param("q", "합성카페&분점")))
                .andExpect(status().isOk()));
        assertThat(keyword.at("/items/0/name").asText()).isEqualTo("합성 카페");
        assertThat(keyword.at("/items/0/distanceMeters").asInt()).isEqualTo(97);
        assertThat(UPSTREAM_REQUEST.get()).contains("/keyword.json", "%26", "KakaoAK synthetic-key");
        var address = json(getAs(USER_A, "/api/v1/places/search?mode=address&q=샘플로")
                .andExpect(status().isOk()));
        assertThat(address.at("/items/0/name").asText()).isEqualTo("합성 주소");
        assertThat(address.at("/items/0/providerPlaceId").isNull()).isTrue();
        assertThat(json(getAs(USER_A, "/api/v1/places").andExpect(status().isOk())).size()).isZero();
    }

    @Test
    void searchChecksDraftOwnershipBeforeCallingProviderAndUsesPhotoLocation() throws Exception {
        var receipt = upload(USER_A, "sample-place", jpegs("place", 1));
        long draftId = receipt.path("draftIds").get(0).asLong();
        jdbc.sql("UPDATE photo SET latitude = 37.5, longitude = 127.5 WHERE user_id = 1").update();
        UPSTREAM_REQUEST.set(null);
        String url = "/api/v1/places/search?mode=nearby&category=cafe&draftId=" + draftId;
        getAs(USER_B, url).andExpect(status().isNotFound());
        assertThat(UPSTREAM_REQUEST.get()).isNull();
        var response = json(getAs(USER_A, url).andExpect(status().isOk()));
        assertThat(response.at("/center/latitude").asDouble()).isEqualTo(37.5);
        assertThat(UPSTREAM_REQUEST.get()).contains("/category.json", "category_group_code=CE7", "x=127.5", "y=37.5");
    }

    @Test
    void linkingOnlyKeepsPersonalFieldsAndReusesProviderIdWithinOwner() throws Exception {
        var input = Map.of("mode", "keyword", "q", "카페", "providerPlaceId", "12345",
                "name", "내 장소", "latitude", 38.0, "longitude", 128.0);
        var place = json(postJson(USER_A, "/api/v1/places/import", input).andExpect(status().isOk()));
        var same = json(postJson(USER_A, "/api/v1/places/import", input).andExpect(status().isOk()));
        var other = json(postJson(USER_B, "/api/v1/places/import", input).andExpect(status().isOk()));
        assertThat(place).isEqualTo(same);
        assertThat(place.path("id")).isNotEqualTo(other.path("id"));
        assertThat(place.path("name").asText()).isEqualTo("내 장소");
        assertThat(place.path("latitude").asDouble()).isEqualTo(38);
        assertThat(place.path("providerUrl").asText()).isEqualTo("https://place.map.kakao.com/12345");
        assertThat(place.has("address")).isFalse();
        postJson(USER_A, "/api/v1/places/import",
                Map.of("mode", "keyword", "q", "카페", "providerPlaceId", "999", "name", "내 장소"))
                .andExpect(status().isConflict());
    }

    @Test
    void relinkingFillsMissingCoordinatesButNeverOverwritesSavedOnes() throws Exception {
        jdbc.sql("DELETE FROM place WHERE provider_place_id = '12345'").update();
        var withoutPin = Map.of("mode", "keyword", "q", "카페", "providerPlaceId", "12345", "name", "내 장소");
        var first = json(postJson(USER_A, "/api/v1/places/import", withoutPin).andExpect(status().isOk()));
        assertThat(first.path("latitude").isNull()).isTrue();

        var withPin = Map.of("mode", "keyword", "q", "카페", "providerPlaceId", "12345",
                "name", "다른 이름", "latitude", 38.0, "longitude", 128.0);
        var filled = json(postJson(USER_A, "/api/v1/places/import", withPin).andExpect(status().isOk()));
        assertThat(filled.path("id")).isEqualTo(first.path("id"));
        assertThat(filled.path("name").asText()).isEqualTo("내 장소");
        assertThat(filled.path("latitude").asDouble()).isEqualTo(38);
        assertThat(filled.path("longitude").asDouble()).isEqualTo(128);

        var moved = Map.of("mode", "keyword", "q", "카페", "providerPlaceId", "12345",
                "name", "내 장소", "latitude", 37.0, "longitude", 127.0);
        var kept = json(postJson(USER_A, "/api/v1/places/import", moved).andExpect(status().isOk()));
        assertThat(kept.path("latitude").asDouble()).isEqualTo(38);
    }

    @Test
    void reportsProviderFailureWhileManualCreationStillWorks() throws Exception {
        try {
            UPSTREAM_STATUS.set(429);
            var error = json(getAs(USER_A, "/api/v1/places/search?mode=keyword&q=카페")
                    .andExpect(status().isTooManyRequests()));
            assertThat(error.path("code").asText()).isEqualTo("PLACE_RATE_LIMITED");
            postJson(USER_A, "/api/v1/places", Map.of("name", "직접 기록한 장소")).andExpect(status().isCreated());
        } finally {
            UPSTREAM_STATUS.set(200);
        }
    }
}
