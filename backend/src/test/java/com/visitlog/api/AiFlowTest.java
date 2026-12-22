package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.visitlog.api.ai.VisitTagging;

/** Keyword classification, AI search interpretation and journal drafts against a local fake of the Gemini proxy. */
class AiFlowTest extends ApiTestSupport {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String KEY = "synthetic-gms-key";
    private static final List<Recorded> REQUESTS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger FAIL_STATUS = new AtomicInteger();
    private static final AtomicReference<String> PHOTO_OUTPUT = new AtomicReference<>();
    private static final AtomicReference<String> QUERY_OUTPUT = new AtomicReference<>();
    private static final AtomicReference<String> JOURNAL_OUTPUT = new AtomicReference<>();
    private static final HttpServer SERVER = server();

    private record Recorded(String apiKey, String body) {
        JsonNode json() throws IOException {
            return MAPPER.readTree(body);
        }
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("visitlog.ai.enabled", () -> true);
        registry.add("visitlog.ai.api-key", () -> KEY);
        registry.add("visitlog.ai.endpoint",
                () -> "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/interactions");
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @Autowired
    VisitTagging tagging;

    @BeforeEach
    void reset() {
        jdbc.sql("DELETE FROM day_journal").update();
        REQUESTS.clear();
        FAIL_STATUS.set(0);
        PHOTO_OUTPUT.set("{\"keywords\": [\"sea\", \"spaceship\", \"nature\", \"cafe\", \"pet\"]}");
        QUERY_OUTPUT.set("{\"keywords\": []}");
        JOURNAL_OUTPUT.set("{\"title\": \"바다\", \"body\": \"좋았다\"}");
    }

    @Test
    void confirmedVisitIsClassifiedFromThumbnailsAndUserChoicesWin() throws Exception {
        long place = createPlace(USER_A, "합성 해변", 35.1, 129.1).get("id").asLong();
        JsonNode visit = confirmedVisit(USER_A, "private-file-name", 2, "2026-08-01", "10:00", place);
        long id = visit.get("id").asLong();
        assertThat(visit.get("keywordStatus").asText()).isEqualTo("QUEUED");
        getAs(USER_A, "/api/v1/ai/capabilities").andExpect(jsonPath("$.keywords").value(true))
                .andExpect(jsonPath("$.journalDraft").value(true));

        assertThat(tagging.runOnce()).isTrue();
        JsonNode tagged = visit(USER_A, id);
        assertThat(tagged.get("keywordStatus").asText()).isEqualTo("DONE");
        assertThat(codes(tagged)).containsExactly("cafe", "sea", "nature");
        assertThat(tagged.at("/keywords/0/source").asText()).isEqualTo("AI");
        assertThat(tagged.get("version").asInt()).isEqualTo(visit.get("version").asInt());

        assertThat(REQUESTS).hasSize(1);
        Recorded call = REQUESTS.get(0);
        assertThat(call.apiKey()).isEqualTo(KEY);
        JsonNode request = call.json();
        assertThat(request.path("store").isBoolean()).isTrue();
        assertThat(request.path("store").asBoolean(true)).isFalse();
        assertThat(request.path("model").asText()).isEqualTo("gemini-3.8-flash");
        assertThat(request.at("/input/1/type").asText()).isEqualTo("image");
        assertThat(request.at("/input/1/mime_type").asText()).isEqualTo("image/jpeg");
        assertThat(request.at("/input/2/type").asText()).isEqualTo("image");
        assertThat(request.at("/input/0/text").asText()).contains("합성 해변");
        assertThat(request.at("/response_format/properties/keywords/items/enum").size()).isEqualTo(16);
        assertThat(call.body()).doesNotContain("private-file-name").doesNotContain("35.1").doesNotContain("129.1");
        assertThat(tagging.runOnce()).isFalse();

        JsonNode edited = json(putKeywords(USER_A, id, tagged.get("version").asInt(), List.of("mountain"))
                .andExpect(status().isOk()));
        assertThat(codes(edited)).containsExactly("mountain");
        assertThat(edited.get("keywordStatus").asText()).isEqualTo("SKIPPED");

        // Even if the row is queued again behind the user's back, USER keywords are never replaced.
        jdbc.sql("UPDATE visit_tagging SET status = 'QUEUED' WHERE visit_id = :v").param("v", id).update();
        assertThat(tagging.runOnce()).isTrue();
        JsonNode kept = visit(USER_A, id);
        assertThat(codes(kept)).containsExactly("mountain");
        assertThat(kept.at("/keywords/0/source").asText()).isEqualTo("USER");
        assertThat(kept.get("keywordStatus").asText()).isEqualTo("SKIPPED");
        assertThat(REQUESTS).hasSize(1);

        // Retag clears everything (USER included) and classifies again.
        postJson(USER_B, "/api/v1/visits/" + id + "/keywords/retag", Map.of()).andExpect(status().isNotFound());
        JsonNode retagged = json(postJson(USER_A, "/api/v1/visits/" + id + "/keywords/retag", Map.of())
                .andExpect(status().isAccepted()));
        assertThat(retagged.get("keywords").isEmpty()).isTrue();
        assertThat(retagged.get("keywordStatus").asText()).isEqualTo("QUEUED");
        PHOTO_OUTPUT.set("{\"keywords\": [\"sea\"]}");
        assertThat(tagging.runOnce()).isTrue();
        assertThat(codes(visit(USER_A, id))).containsExactly("sea");
    }

    @Test
    void existingVisitsWithoutQueueRowsAreBackfilledAndVisitsWithoutThumbnailsSkipped() throws Exception {
        long legacy = confirmedVisit(USER_A, "legacy", 1, "2026-08-02", null, null).get("id").asLong();
        long noPhotos = confirmedVisit(USER_B, "no-photos", 1, "2026-08-02", null, null).get("id").asLong();
        jdbc.sql("DELETE FROM visit_tagging").update();
        jdbc.sql("UPDATE photo SET thumbnail_key = 'missing/none.jpg' WHERE id IN "
                + "(SELECT photo_id FROM visit_photo WHERE visit_id = :v)").param("v", noPhotos).update();
        assertThat(visit(USER_A, legacy).get("keywordStatus").isNull()).isTrue();

        assertThat(tagging.runOnce()).isTrue();
        assertThat(tagging.runOnce()).isTrue();
        assertThat(tagging.runOnce()).isFalse();
        assertThat(visit(USER_A, legacy).get("keywordStatus").asText()).isEqualTo("DONE");
        JsonNode skipped = visit(USER_B, noPhotos);
        assertThat(skipped.get("keywordStatus").asText()).isEqualTo("SKIPPED");
        assertThat(skipped.get("keywords").isEmpty()).isTrue();
        assertThat(REQUESTS).hasSize(1);
    }

    @Test
    void providerFailuresAreRetriedAfterFiveAndSixtySecondsThenFail() throws Exception {
        long id = confirmedVisit(USER_A, "failing", 1, "2026-08-03", null, null).get("id").asLong();
        FAIL_STATUS.set(500);

        assertThat(tagging.runOnce()).isTrue();
        assertThat(row(id, "status")).isEqualTo("QUEUED");
        assertThat(row(id, "attempts")).isEqualTo("1");
        assertThat(nextAttemptAt(id)).isAfter(now().plusSeconds(3)).isBefore(now().plusSeconds(6));
        assertThat(tagging.runOnce()).isFalse();

        makeDue(id);
        assertThat(tagging.runOnce()).isTrue();
        assertThat(row(id, "attempts")).isEqualTo("2");
        assertThat(nextAttemptAt(id)).isAfter(now().plusSeconds(50));

        makeDue(id);
        PHOTO_OUTPUT.set("{\"keywords\": [\"se"); // broken output also counts as a provider failure
        FAIL_STATUS.set(0);
        assertThat(tagging.runOnce()).isTrue();
        assertThat(row(id, "attempts")).isEqualTo("3");
        assertThat(row(id, "status")).isEqualTo("FAILED");
        assertThat(visit(USER_A, id).get("keywordStatus").asText()).isEqualTo("FAILED");
        makeDue(id);
        assertThat(tagging.runOnce()).isFalse();
        assertThat(REQUESTS).hasSize(3);
    }

    @Test
    void searchUsesModelInterpretationOnlyWhenTheDictionaryFindsNothing() throws Exception {
        JsonNode night = confirmedVisit(USER_A, "night", 1, "2026-08-04", null, null);
        putKeywords(USER_A, night.get("id").asLong(), night.get("version").asInt(), List.of("night_view"))
                .andExpect(status().isOk());
        journal(USER_A, "2026-08-04", "하루");
        QUERY_OUTPUT.set("{\"keywords\": [\"night_view\", \"spaceship\"]}");

        // MockMvc encodes the URI template itself.
        String q = "반짝이는 도시 풍경";
        getAs(USER_A, "/api/v1/search/interpret?q=" + q).andExpect(status().isOk())
                .andExpect(jsonPath("$.keywords.length()").value(1))
                .andExpect(jsonPath("$.keywords[0]").value("night_view"));
        getAs(USER_A, "/api/v1/visits/page?q=" + q).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(night.get("id").asLong()));
        getAs(USER_A, "/api/v1/journals/page?q=" + q).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].localDate").value("2026-08-04"));
        assertThat(REQUESTS).hasSize(1); // cached for the later searches
        assertThat(REQUESTS.get(0).json().at("/input/0/text").asText()).contains("반짝이는 도시 풍경");
        assertThat(REQUESTS.get(0).json().at("/input/1").isMissingNode()).isTrue();

        getAs(USER_A, "/api/v1/search/interpret?q=" + "카페").andExpect(jsonPath("$.keywords[0]").value("cafe"));
        assertThat(REQUESTS).hasSize(1);

        FAIL_STATUS.set(503);
        getAs(USER_A, "/api/v1/search/interpret?q=" + "어딘가 새로운").andExpect(status().isOk())
                .andExpect(jsonPath("$.keywords").isEmpty());
        getAs(USER_A, "/api/v1/visits/page?q=" + "또 다른 무언가").andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void journalDraftSendsOnlyThatDaysFactsWithoutCompanionNames() throws Exception {
        long place = createPlace(USER_A, "합성 해변", 35.1, 129.1).get("id").asLong();
        long morning = confirmedVisit(USER_A, "draft-morning", 1, "2026-08-05", "09:00", place).get("id").asLong();
        long evening = confirmedVisit(USER_A, "draft-evening", 1, "2026-08-05", "19:30", null).get("id").asLong();
        confirmedVisit(USER_A, "draft-other-day", 1, "2026-08-06", "12:00", null);
        jdbc.sql("UPDATE visit SET companion = '김비밀친구', note = '파도 소리가 컸다', rating = 5 WHERE id = :id")
                .param("id", morning).update();
        jdbc.sql("UPDATE visit SET note = '다른 날 메모 아님' WHERE id = :id").param("id", evening).update();
        jdbc.sql("""
                INSERT INTO daily_weather (local_date, latitude, longitude, next_attempt_at, weather_code, low_c, high_c,
                    time_zone, provisional, fetched_at)
                VALUES ('2026-08-05', 35.10, 129.10, :now, 0, 24.0, 31.5, 'Asia/Seoul', false, :now)
                """).param("now", LocalDateTime.of(2026, 8, 6, 0, 0)).update();
        journal(USER_A, "2026-08-05", "기존 제목");
        JsonNode seaVisit = visit(USER_A, morning);
        putKeywords(USER_A, morning, seaVisit.get("version").asInt(), List.of("sea")).andExpect(status().isOk());
        JOURNAL_OUTPUT.set(MAPPER.writeValueAsString(Map.of("title", "가".repeat(55), "body", "나".repeat(1300))));

        JsonNode draft = json(postJson(USER_A, "/api/v1/journals/2026-08-05/draft", Map.of())
                .andExpect(status().isOk()));
        assertThat(draft.get("title").asText()).hasSize(40);
        assertThat(draft.get("body").asText()).hasSize(1000);
        assertThat(draft.size()).isEqualTo(2);

        Recorded call = REQUESTS.get(REQUESTS.size() - 1);
        assertThat(call.apiKey()).isEqualTo(KEY);
        assertThat(call.json().path("store").asBoolean(true)).isFalse();
        String prompt = call.json().at("/input/0/text").asText();
        assertThat(call.body()).doesNotContain("김비밀친구").doesNotContain("draft-");
        assertThat(prompt).contains("\"withCompanion\":true", "합성 해변", "09:00", "19:30", "바다", "파도 소리가 컸다",
                "맑음", "평온함", "\"rating\":5");
        assertThat(prompt.indexOf("09:00")).isLessThan(prompt.indexOf("19:30"));
        assertThat(prompt).doesNotContain("12:00");
        // The saved journal is not touched.
        assertThat(jdbc.sql("SELECT title FROM day_journal WHERE user_id = 1 AND local_date = '2026-08-05'")
                .query(String.class).single()).isEqualTo("기존 제목");

        postJson(USER_A, "/api/v1/journals/2026-01-09/draft", Map.of()).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("NO_VISITS"));
        postJson(USER_B, "/api/v1/journals/2026-08-05/draft", Map.of()).andExpect(status().isUnprocessableEntity());
        postJson(USER_A, "/api/v1/journals/not-a-date/draft", Map.of()).andExpect(status().isBadRequest());

        FAIL_STATUS.set(500);
        postJson(USER_A, "/api/v1/journals/2026-08-05/draft", Map.of()).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("AI_UNAVAILABLE"));
        FAIL_STATUS.set(0);
        JOURNAL_OUTPUT.set("{\"title\": \"\", \"body\": \"\"}");
        postJson(USER_A, "/api/v1/journals/2026-08-05/draft", Map.of()).andExpect(status().isBadGateway());
    }

    @Test
    void journalDraftsAreLimitedToFivePerUserPerMinute() throws Exception {
        confirmedVisit(USER_B, "rate", 1, "2026-08-07", null, null);
        for (int i = 0; i < 5; i++) {
            postJson(USER_B, "/api/v1/journals/2026-08-07/draft", Map.of()).andExpect(status().isOk());
        }
        postJson(USER_B, "/api/v1/journals/2026-08-07/draft", Map.of()).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AI_RATE_LIMITED"));
        assertThat(REQUESTS).hasSize(5);
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode visit(long userId, long id) throws Exception {
        return json(getAs(userId, "/api/v1/visits/" + id).andExpect(status().isOk()));
    }

    private ResultActions putKeywords(long userId, long visitId, int version, List<String> keywords) throws Exception {
        return mvc.perform(as(userId, put("/api/v1/visits/" + visitId + "/keywords"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("version", version, "keywords", keywords))));
    }

    private void journal(long userId, String date, String title) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("version", null);
        request.put("title", title);
        request.put("mood", "CALM");
        mvc.perform(as(userId, put("/api/v1/journals/" + date)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request))).andExpect(status().isCreated());
    }

    private String row(long visitId, String column) {
        return jdbc.sql("SELECT " + column + " FROM visit_tagging WHERE visit_id = :v")
                .param("v", visitId).query(String.class).single();
    }

    private LocalDateTime nextAttemptAt(long visitId) {
        return jdbc.sql("SELECT next_attempt_at FROM visit_tagging WHERE visit_id = :v")
                .param("v", visitId).query(LocalDateTime.class).single();
    }

    private void makeDue(long visitId) {
        jdbc.sql("UPDATE visit_tagging SET next_attempt_at = :t WHERE visit_id = :v")
                .param("t", now().minusSeconds(1)).param("v", visitId).update();
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static List<String> codes(JsonNode visit) {
        List<String> codes = new ArrayList<>();
        visit.get("keywords").forEach(k -> codes.add(k.get("code").asText()));
        return codes;
    }


    private static HttpServer server() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/interactions", exchange -> {
                try (exchange) {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    REQUESTS.add(new Recorded(exchange.getRequestHeaders().getFirst("x-goog-api-key"), body));
                    int failure = FAIL_STATUS.get();
                    if (failure != 0) {
                        exchange.sendResponseHeaders(failure, -1);
                        return;
                    }
                    JsonNode request = MAPPER.readTree(body);
                    String output;
                    if (request.at("/response_format/properties/title").isObject()) {
                        output = JOURNAL_OUTPUT.get();
                    } else if (request.at("/input/1/type").asText().equals("image")) {
                        output = PHOTO_OUTPUT.get();
                    } else {
                        output = QUERY_OUTPUT.get();
                    }
                    byte[] response = MAPPER.writeValueAsBytes(Map.of("status", "completed", "steps", List.of(
                            Map.of("type", "thought", "signature", "synthetic"),
                            Map.of("type", "model_output", "content", List.of(Map.of("type", "text", "text", output))))));
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, response.length);
                    exchange.getResponseBody().write(response);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
