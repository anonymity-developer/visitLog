package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.sun.net.httpserver.HttpServer;
import com.visitlog.api.place.PlaceCategoryBackfill;

class PlaceSearchTest extends ApiTestSupport {
    @Autowired
    private PlaceCategoryBackfill backfill;
    private static final HttpServer SERVER = mockServer();
    private static final AtomicInteger UPSTREAM_STATUS = new AtomicInteger(200);
    private static final AtomicReference<String> UPSTREAM_REQUEST = new AtomicReference<>();
    private static final AtomicInteger UPSTREAM_CALLS = new AtomicInteger();
    private static final String POI = """
            {"documents":[{"id":"12345","place_name":"합성 카페","road_address_name":"샘플로 5",
            "category_name":"음식점 > 카페","category_group_code":"CE7","x":"127.001","y":"37.001","distance":"97"}]}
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
                    UPSTREAM_CALLS.incrementAndGet();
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
    void renamesAndRemovesOnlyOwnedSavedPlacesWithoutDeletingExistingDraftReferences() throws Exception {
        var place = json(postJson(USER_A, "/api/v1/places", Map.of("name", "내 가게"))
                .andExpect(status().isCreated()));
        long id = place.path("id").asLong();
        String path = "/api/v1/places/" + id;
        var receipt = upload(USER_A, "saved-place", jpegs("saved-place", 1));
        long draftId = receipt.path("draftIds").get(0).asLong();
        String draftPath = "/api/v1/drafts/" + draftId;
        patchJson(USER_A, draftPath, draftEdit(0, "2026-12-01", null, id, null, null)).andExpect(status().isOk());

        patchJson(USER_B, path, Map.of("name", "타인 별명")).andExpect(status().isNotFound());
        mvc.perform(as(USER_B, delete(path))).andExpect(status().isNotFound());
        var renamed = json(patchJson(USER_A, path, Map.of("name", "새 별명")).andExpect(status().isOk()));
        assertThat(renamed.path("name").asText()).isEqualTo("새 별명");
        mvc.perform(as(USER_A, delete(path))).andExpect(status().isNoContent());
        assertThat(ids(json(getAs(USER_A, "/api/v1/places").andExpect(status().isOk())))).doesNotContain(id);
        String batchDrafts = "/api/v1/uploads/" + receipt.path("batchId").asLong() + "/drafts";
        assertThat(json(getAs(USER_A, batchDrafts).andExpect(status().isOk())).at("/0/place/name").asText()).isEqualTo("새 별명");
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
    void suggestsTheClosestNearbyPlacesOnceAndImportsThePickedOne() throws Exception {
        long withGps = upload(USER_A, "suggest-gps", jpegs("suggest-gps", 1)).path("draftIds").get(0).asLong();
        jdbc.sql("UPDATE photo SET latitude = 37.61, longitude = 127.61 WHERE id IN "
                + "(SELECT photo_id FROM draft_photo WHERE draft_id = :d)").param("d", withGps).update();
        String url = "/api/v1/places/search?mode=suggest&draftId=" + withGps;
        getAs(USER_B, url).andExpect(status().isNotFound());

        UPSTREAM_CALLS.set(0);
        var first = json(getAs(USER_A, url).andExpect(status().isOk()));
        // Seven Kakao category groups are asked; the same place is listed once.
        assertThat(UPSTREAM_CALLS.get()).isEqualTo(7);
        assertThat(first.get("mine")).isEmpty();
        assertThat(first.get("items")).hasSize(1);
        assertThat(first.at("/items/0/providerPlaceId").asText()).isEqualTo("12345");
        assertThat(first.at("/items/0/distanceMeters").asInt()).isEqualTo(97);
        getAs(USER_A, url).andExpect(status().isOk());
        assertThat(UPSTREAM_CALLS.get()).isEqualTo(7); // cached

        // Picking a suggestion goes through the usual import, which re-checks the result.
        var place = json(postJson(USER_A, "/api/v1/places/import", Map.of("providerPlaceId", "12345",
                "mode", "suggest", "draftId", withGps, "wide", false, "name", "합성 카페",
                "latitude", 37.6105, "longitude", 127.6105)).andExpect(status().isOk()));
        assertThat(place.get("categoryCode").asText()).isEqualTo("CE7");
        assertThat(UPSTREAM_CALLS.get()).isEqualTo(7);

        // Once saved (pin about 70m away), the place comes back as the user's own nearby place, not as Kakao's.
        var again = json(getAs(USER_A, url).andExpect(status().isOk()));
        assertThat(again.at("/mine/0/place/id").asLong()).isEqualTo(place.get("id").asLong());
        assertThat(again.at("/mine/0/distanceMeters").asInt()).isBetween(50, 90);
        assertThat(again.get("items")).isEmpty();

        long noGps = upload(USER_A, "suggest-none", jpegs("suggest-none", 1)).path("draftIds").get(0).asLong();
        getAs(USER_A, "/api/v1/places/search?mode=suggest&draftId=" + noGps).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        assertThat(UPSTREAM_CALLS.get()).isEqualTo(7);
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
    void linkingStoresConfirmedFieldsAndReusesProviderIdWithinOwner() throws Exception {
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
        // The address comes from the server-side search result, not from the client.
        assertThat(place.path("address").asText()).isEqualTo("샘플로 5");
        // Kakao's category is stored as given: group code and path.
        assertThat(place.path("categoryCode").asText()).isEqualTo("CE7");
        assertThat(place.path("categoryName").asText()).isEqualTo("음식점 > 카페");
        assertThat(json(getAs(USER_A, "/api/v1/places").andExpect(status().isOk())).findValuesAsText("categoryCode"))
                .contains("CE7");
        postJson(USER_A, "/api/v1/places/import",
                Map.of("mode", "keyword", "q", "카페", "providerPlaceId", "999", "name", "내 장소"))
                .andExpect(status().isConflict());
    }

    @Test
    void backfillFillsCategoriesOfOlderKakaoPlacesOnceAndLeavesHandPinsAlone() throws Exception {
        jdbc.sql("DELETE FROM place WHERE provider_place_id IN ('12345', '777')").update();
        jdbc.sql("""
                INSERT INTO place (user_id, name, latitude, longitude, provider, provider_place_id, created_at)
                VALUES (1, '합성 카페', 37.001, 127.001, 'KAKAO', '12345', CURRENT_TIMESTAMP),
                       (1, '이름 바꾼 곳', 37.001, 127.001, 'KAKAO', '777', CURRENT_TIMESTAMP),
                       (1, '손으로 찍은 곳', 37.001, 127.001, NULL, NULL, CURRENT_TIMESTAMP)
                """).update();

        assertThat(backfill.fillBatch(10)).isEqualTo(2);

        var rows = jdbc.sql("""
                SELECT COALESCE(provider_place_id, 'hand'), category_code, category_name, address FROM place
                WHERE user_id = 1 AND name IN ('합성 카페', '이름 바꾼 곳', '손으로 찍은 곳') ORDER BY name
                """).query((rs, n) -> rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getString(3) + "|" + rs.getString(4))
                .list();
        // Found by id: Kakao's category and address. Not found: checked with an empty code. Hand pin: untouched.
        assertThat(rows).containsExactlyInAnyOrder("12345|CE7|음식점 > 카페|샘플로 5", "777||null|null",
                "hand|null|null|null");
        assertThat(backfill.fillBatch(10)).isZero();
        jdbc.sql("DELETE FROM place WHERE name IN ('합성 카페', '이름 바꾼 곳', '손으로 찍은 곳') AND user_id = 1").update();
    }

    @Test
    void relinkingAppliesTheNewlyConfirmedAliasAndPin() throws Exception {
        jdbc.sql("DELETE FROM place WHERE provider_place_id = '12345'").update();
        var withoutPin = Map.of("mode", "keyword", "q", "카페", "providerPlaceId", "12345", "name", "내 장소");
        var first = json(postJson(USER_A, "/api/v1/places/import", withoutPin).andExpect(status().isOk()));
        assertThat(first.path("latitude").isNull()).isTrue();
        jdbc.sql("UPDATE place SET saved = FALSE WHERE id = :id").param("id", first.path("id").asLong()).update();

        var withPin = Map.of("mode", "keyword", "q", "카페", "providerPlaceId", "12345",
                "name", "다른 이름", "latitude", 38.0, "longitude", 128.0);
        var renamed = json(postJson(USER_A, "/api/v1/places/import", withPin).andExpect(status().isOk()));
        assertThat(renamed.path("id")).isEqualTo(first.path("id"));
        assertThat(renamed.path("name").asText()).isEqualTo("다른 이름");
        assertThat(renamed.path("latitude").asDouble()).isEqualTo(38);
        assertThat(renamed.path("longitude").asDouble()).isEqualTo(128);
        assertThat(json(getAs(USER_A, "/api/v1/places").andExpect(status().isOk())).findValuesAsText("name"))
                .contains("다른 이름");

        // Picking it again without a pin keeps the saved pin.
        var kept = json(postJson(USER_A, "/api/v1/places/import", withoutPin).andExpect(status().isOk()));
        assertThat(kept.path("name").asText()).isEqualTo("내 장소");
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
