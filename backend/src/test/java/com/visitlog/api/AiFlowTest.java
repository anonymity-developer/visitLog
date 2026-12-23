package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.visitlog.api.ai.Vectors;
import com.visitlog.api.ai.VisitTagging;

/**
 * AI search indexing, related-term and vector search, and journal drafts against a local fake of the Gemini proxy.
 * The fake embedding counts concept words, so "햄버거" and a burger shop's document point the same way.
 */
class AiFlowTest extends ApiTestSupport {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String KEY = "synthetic-gms-key";
    private static final String EMBEDDING_MODEL = "gemini-embedding-2";
    private static final List<Recorded> REQUESTS = new CopyOnWriteArrayList<>();
    private static final List<Recorded> EMBEDS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger FAIL_STATUS = new AtomicInteger();
    private static final AtomicInteger EMBED_FAIL_STATUS = new AtomicInteger();
    private static final AtomicReference<String> INDEX_OUTPUT = new AtomicReference<>();
    private static final AtomicReference<String> QUERY_OUTPUT = new AtomicReference<>();
    private static final AtomicReference<String> JOURNAL_OUTPUT = new AtomicReference<>();
    private static final List<List<String>> CONCEPTS = List.of(
            List.of("햄버거", "버거", "패스트푸드", "분식", "끼니"),
            List.of("바다", "해변", "파도"),
            List.of("조용", "산책"));
    private static final HttpServer SERVER = server();

    private record Recorded(String apiKey, String body) {
        JsonNode json() throws IOException {
            return MAPPER.readTree(body);
        }
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        String base = "http://127.0.0.1:" + SERVER.getAddress().getPort();
        registry.add("visitlog.ai.enabled", () -> true);
        registry.add("visitlog.ai.api-key", () -> KEY);
        registry.add("visitlog.ai.endpoint", () -> base + "/interactions");
        registry.add("visitlog.ai.embedding.endpoint", () -> base + "/embed");
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @Autowired
    VisitTagging tagging;

    @Autowired
    com.visitlog.api.ai.QueryInterpreter interpreter;

    @BeforeEach
    void reset() {
        jdbc.sql("DELETE FROM day_journal").update();
        REQUESTS.clear();
        EMBEDS.clear();
        FAIL_STATUS.set(0);
        EMBED_FAIL_STATUS.set(0);
        INDEX_OUTPUT.set("{\"tags\": [\"바다\"], \"description\": \"해변\"}");
        QUERY_OUTPUT.set("{\"terms\": []}");
        JOURNAL_OUTPUT.set("{\"title\": \"바다\", \"body\": \"좋았다\"}");
    }

    @Test
    void confirmedVisitIsIndexedWithHiddenTagsDescriptionAndEmbedding() throws Exception {
        long place = createPlace(USER_A, "합성 버거집", 35.1, 129.1).get("id").asLong();
        long id = confirmedVisit(USER_A, "private-file-name", 2, "2026-08-01", "10:00", place).get("id").asLong();
        jdbc.sql("UPDATE visit SET companion = '김비밀친구', note = '감자튀김이 바삭했다' WHERE id = :id")
                .param("id", id).update();
        INDEX_OUTPUT.set(MAPPER.writeValueAsString(Map.of(
                "tags", List.of("햄버거", "Burger", "햄버거", " 감자튀김 ", 3, "가".repeat(21)),
                "description", "수제버거와 감자튀김을 파는 식당")));
        getAs(USER_A, "/api/v1/ai/capabilities").andExpect(jsonPath("$.search").value(true))
                .andExpect(jsonPath("$.vectorSearch").value(true)).andExpect(jsonPath("$.journalDraft").value(true));

        assertThat(tagging.runOnce()).isTrue();
        assertThat(queue(id, "status")).isEqualTo("DONE");
        assertThat(tags(id)).containsExactlyInAnyOrder("햄버거", "burger", "감자튀김");
        assertThat(jdbc.sql("SELECT description FROM visit_search_doc WHERE visit_id = :v").param("v", id)
                .query(String.class).single()).isEqualTo("수제버거와 감자튀김을 파는 식당");
        assertThat(jdbc.sql("SELECT embedding_model FROM visit_search_doc WHERE visit_id = :v").param("v", id)
                .query(String.class).single()).isEqualTo(EMBEDDING_MODEL);
        assertThat(storedVector(id)).hasSize(4);
        // The hidden index is not part of the visit response, and indexing does not change the visit version.
        JsonNode visit = json(getAs(USER_A, "/api/v1/visits/" + id).andExpect(status().isOk()));
        assertThat(visit.has("keywords")).isFalse();
        assertThat(visit.get("version").asInt()).isZero();

        assertThat(REQUESTS).hasSize(1);
        Recorded call = REQUESTS.get(0);
        assertThat(call.apiKey()).isEqualTo(KEY);
        JsonNode request = call.json();
        assertThat(request.path("store").asBoolean(true)).isFalse();
        assertThat(request.path("model").asText()).isEqualTo("gemini-3.8-flash");
        assertThat(request.at("/input/1/type").asText()).isEqualTo("image");
        assertThat(request.at("/input/2/mime_type").asText()).isEqualTo("image/jpeg");
        assertThat(request.at("/input/0/text").asText()).contains("합성 버거집", "감자튀김이 바삭했다", "주재료");
        assertThat(call.body()).doesNotContain("김비밀친구").doesNotContain("private-file-name")
                .doesNotContain("35.1").doesNotContain("129.1");

        assertThat(EMBEDS).hasSize(1);
        JsonNode embed = EMBEDS.get(0).json();
        assertThat(EMBEDS.get(0).apiKey()).isEqualTo(KEY);
        assertThat(embed.path("taskType").asText()).isEqualTo("RETRIEVAL_DOCUMENT");
        assertThat(embed.path("model").asText()).isEqualTo("models/" + EMBEDDING_MODEL);
        String document = embed.at("/content/parts/0/text").asText();
        assertThat(document).contains("합성 버거집", "햄버거", "수제버거와 감자튀김을 파는 식당");
        assertThat(EMBEDS.get(0).body()).doesNotContain("김비밀친구").doesNotContain("감자튀김이 바삭했다");
        assertThat(tagging.runOnce()).isFalse();
    }

    @Test
    void searchRanksTextThenTagsThenAiRelatedTermsThenVectorSimilarity() throws Exception {
        long plain = createPlace(USER_A, "알파", null, null).get("id").asLong();
        long chickenPlace = createPlace(USER_A, "동네 치킨집", null, null).get("id").asLong();
        long text = confirmedVisit(USER_A, "text", 1, "2026-09-01", null, plain).get("id").asLong();
        long tag = confirmedVisit(USER_A, "tag", 1, "2026-09-02", null, plain).get("id").asLong();
        long pizza = confirmedVisit(USER_A, "pizza", 1, "2026-09-03", null, plain).get("id").asLong();
        long chicken = confirmedVisit(USER_A, "chicken", 1, "2026-09-04", null, chickenPlace).get("id").asLong();
        long snack = confirmedVisit(USER_A, "snack", 1, "2026-09-05", null, plain).get("id").asLong();
        long sea = confirmedVisit(USER_A, "sea", 1, "2026-09-06", null, plain).get("id").asLong();
        long otherPizza = confirmedVisit(USER_B, "other", 1, "2026-09-03", null, null).get("id").asLong();
        jdbc.sql("UPDATE visit SET note = '햄버거가 맛있었다' WHERE id = :id").param("id", text).update();
        index(tag, "분식 햄버거", "햄버거");
        index(pizza, "화덕 피자", "화덕피자", "양식");
        index(chicken, "치킨", "야식");
        index(snack, "분식 끼니", "떡볶이");
        index(sea, "바다 해변", "바다");
        index(otherPizza, "피자", "피자");
        QUERY_OUTPUT.set("{\"terms\": [\"햄버거\", \"버거\", \"피자\", \"치킨\"]}");

        String q = "햄버거";
        assertThat(search(q, Map.of())).containsExactly(text, tag, chicken, pizza, snack);
        assertThat(REQUESTS).hasSize(1);
        assertThat(REQUESTS.get(0).json().at("/input/0/text").asText()).contains("햄버거");
        assertThat(REQUESTS.get(0).json().at("/input/1").isMissingNode()).isTrue();
        assertThat(EMBEDS).hasSize(1);
        assertThat(EMBEDS.get(0).json().path("taskType").asText()).isEqualTo("RETRIEVAL_QUERY");

        // Cached for later pages and the interpret endpoint.
        assertThat(search(q, Map.of("from", "2026-09-03"))).containsExactly(chicken, pizza, snack);
        getAs(USER_A, "/api/v1/search/interpret?q=" + q).andExpect(status().isOk())
                .andExpect(jsonPath("$.terms[2]").value("피자")).andExpect(jsonPath("$.vector").value(true));
        JsonNode first = json(mvc.perform(as(USER_A, get("/api/v1/visits/page")).param("q", q).param("limit", "3"))
                .andExpect(status().isOk()));
        assertThat(ids(first.get("items"))).containsExactly(text, tag, chicken);
        JsonNode second = json(mvc.perform(as(USER_A, get("/api/v1/visits/page")).param("q", q).param("limit", "3")
                .param("cursor", first.get("nextCursor").asText())).andExpect(status().isOk()));
        assertThat(ids(second.get("items"))).containsExactly(pizza, snack);
        assertThat(second.get("nextCursor").isNull()).isTrue();
        assertThat(REQUESTS).hasSize(1);
        assertThat(EMBEDS).hasSize(1);

        // Vector search alone finds a visit no word matches.
        QUERY_OUTPUT.set("{\"terms\": []}");
        assertThat(search("간단한 끼니 때우기", Map.of())).containsExactly(snack, tag); // most similar first
    }

    @Test
    void interpretationIsStoredSoTheSameTextAlwaysSearchesTheSameWay() throws Exception {
        long plain = createPlace(USER_A, "알파", null, null).get("id").asLong();
        long palace = confirmedVisit(USER_A, "palace", 1, "2026-09-30", null, plain).get("id").asLong();
        index(palace, null, "고궁", "야경");
        QUERY_OUTPUT.set("{\"terms\": [\"궁궐\", \"고궁\", \"궁전\"]}");

        assertThat(search("궁궐", Map.of())).containsExactly(palace);
        assertThat(REQUESTS).hasSize(1);
        assertThat(REQUESTS.get(0).json().at("/generation_config/temperature").asDouble(1)).isZero();
        assertThat(EMBEDS).hasSize(1);
        assertThat(jdbc.sql("SELECT terms FROM search_interpretation WHERE query_key = '궁궐'")
                .query(String.class).single()).isEqualTo("[\"궁궐\",\"고궁\",\"궁전\"]");

        // After a restart (memory cleared) the model would answer differently, but the stored answer is used.
        interpreter.clearMemoryCache();
        QUERY_OUTPUT.set("{\"terms\": [\"궁전\", \"한옥\"]}");
        assertThat(search("  궁궐 ", Map.of())).containsExactly(palace);
        assertThat(REQUESTS).hasSize(1);
        assertThat(EMBEDS).hasSize(1);

        // Only the part whose model changed is asked again.
        jdbc.sql("UPDATE search_interpretation SET embedding_model = 'older-model'").update();
        interpreter.clearMemoryCache();
        assertThat(search("궁궐", Map.of())).containsExactly(palace);
        assertThat(REQUESTS).hasSize(1);
        assertThat(EMBEDS).hasSize(2);
        assertThat(jdbc.sql("SELECT embedding_model FROM search_interpretation WHERE query_key = '궁궐'")
                .query(String.class).single()).isEqualTo(EMBEDDING_MODEL);

        // A failed answer is not stored, so it is asked again later instead of being kept empty.
        FAIL_STATUS.set(503);
        EMBED_FAIL_STATUS.set(503);
        assertThat(search("성곽", Map.of())).isEmpty();
        assertThat(countRows("SELECT COUNT(*) FROM search_interpretation WHERE query_key = '성곽'")).isZero();
    }

    @Test
    void journalSearchWithAiAlsoMatchesRelatedTerms() throws Exception {
        journal(USER_A, "2026-11-01", "삼겹살 먹은 날");
        journal(USER_A, "2026-11-02", "육류 코너 장보기");
        journal(USER_A, "2026-11-03", "조용한 산책");
        journal(USER_B, "2026-11-01", "남의 삼겹살");
        QUERY_OUTPUT.set("{\"terms\": [\"육류\", \"삼겹살\"]}");

        // Plain text search (the default) does not ask the model.
        assertThat(journalDates("육류", false)).containsExactly("2026-11-02");
        assertThat(REQUESTS).isEmpty();
        // With AI the stored related terms widen it; other users' journals stay out.
        assertThat(journalDates("육류", true)).containsExactly("2026-11-02", "2026-11-01");
        assertThat(REQUESTS).hasSize(1);
    }

    private List<String> journalDates(String q, boolean ai) throws Exception {
        JsonNode body = json(getAs(USER_A, "/api/v1/journals/page?q=" + q + "&ai=" + ai).andExpect(status().isOk()));
        List<String> dates = new ArrayList<>();
        body.get("items").forEach(item -> dates.add(item.get("localDate").asText()));
        return dates;
    }

    @Test
    void genericRelatedTermsAreIgnoredAndTermsOfAnOlderPromptAreAskedAgain() throws Exception {
        long plain = createPlace(USER_A, "알파", null, null).get("id").asLong();
        long pork = confirmedVisit(USER_A, "pork", 1, "2026-10-05", null, plain).get("id").asLong();
        long noodles = confirmedVisit(USER_A, "noodles", 1, "2026-10-06", null, plain).get("id").asLong();
        index(pork, null, "탕수육", "돼지고기", "식당");
        index(noodles, null, "짜장면", "식당");
        QUERY_OUTPUT.set("{\"terms\": [\"고기\", \"돼지고기\", \"식당\", \"맛집\"]}");

        // "식당" would match every restaurant visit, so it does not widen the search.
        assertThat(search("고기", Map.of())).containsExactly(pork);
        getAs(USER_A, "/api/v1/search/interpret?q=" + "고기").andExpect(jsonPath("$.terms.length()").value(2));
        assertThat(REQUESTS).hasSize(1);

        // Terms stored by an older prompt version are asked again.
        jdbc.sql("UPDATE search_interpretation SET terms_model = 'gemini-3.8-flash'").update();
        interpreter.clearMemoryCache();
        assertThat(search("고기", Map.of())).containsExactly(pork);
        assertThat(REQUESTS).hasSize(2);
        assertThat(jdbc.sql("SELECT terms_model FROM search_interpretation WHERE query_key = '고기'")
                .query(String.class).single()).isEqualTo("gemini-3.8-flash/expand-v2");
    }

    @Test
    void textOnlyModeAnswersWithoutTheModelAndKeepsTheSameTopRanks() throws Exception {
        long plain = createPlace(USER_A, "알파", null, null).get("id").asLong();
        long byNote = confirmedVisit(USER_A, "fast-note", 1, "2026-10-01", null, plain).get("id").asLong();
        long byTag = confirmedVisit(USER_A, "fast-tag", 1, "2026-10-02", null, plain).get("id").asLong();
        long related = confirmedVisit(USER_A, "fast-related", 1, "2026-10-03", null, plain).get("id").asLong();
        jdbc.sql("UPDATE visit SET note = '떡볶이 맛집' WHERE id = :id").param("id", byNote).update();
        index(byTag, null, "떡볶이");
        index(related, null, "분식");
        QUERY_OUTPUT.set("{\"terms\": [\"떡볶이\", \"분식\"]}");

        assertThat(search("떡볶이", Map.of("ai", "false"))).containsExactly(byNote, byTag);
        assertThat(REQUESTS).isEmpty();
        assertThat(EMBEDS).isEmpty();
        assertThat(search("떡볶이", Map.of())).containsExactly(byNote, byTag, related);

        JsonNode first = json(mvc.perform(as(USER_A, get("/api/v1/visits/page")).param("q", "떡볶이")
                .param("ai", "false").param("limit", "1")).andExpect(status().isOk()));
        String cursor = first.get("nextCursor").asText();
        mvc.perform(as(USER_A, get("/api/v1/visits/page")).param("q", "떡볶이").param("limit", "1")
                .param("cursor", cursor)).andExpect(status().isBadRequest());
        mvc.perform(as(USER_A, get("/api/v1/visits/page")).param("q", "떡볶이").param("ai", "false")
                .param("limit", "1").param("cursor", cursor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(byTag));
    }

    @Test
    void vectorMatchesMustBeCloseToTheBestScoreNotJustAboveTheFloor() throws Exception {
        long plain = createPlace(USER_A, "알파", null, null).get("id").asLong();
        long beach = confirmedVisit(USER_A, "beach", 1, "2026-09-20", null, plain).get("id").asLong();
        long mixed = confirmedVisit(USER_A, "mixed", 1, "2026-09-21", null, plain).get("id").asLong();
        long food = confirmedVisit(USER_A, "food", 1, "2026-09-22", null, plain).get("id").asLong();
        index(beach, "바다 해변 파도", "모래");
        index(mixed, "바다 조용", "골목"); // cosine about 0.70: above the 0.65 floor, far below the best
        index(food, "분식", "떡볶이");

        assertThat(search("물결치는 곳 파도", Map.of())).containsExactly(beach);
    }

    @Test
    void searchFallsBackWhenEmbeddingsOrTheModelFail() throws Exception {
        long plain = createPlace(USER_A, "알파", null, null).get("id").asLong();
        long pizza = confirmedVisit(USER_A, "pizza-fallback", 1, "2026-09-10", null, plain).get("id").asLong();
        long snack = confirmedVisit(USER_A, "snack-fallback", 1, "2026-09-11", null, plain).get("id").asLong();
        index(pizza, "피자", "피자");
        index(snack, "분식 끼니", "떡볶이");

        EMBED_FAIL_STATUS.set(404);
        QUERY_OUTPUT.set("{\"terms\": [\"피자\"]}");
        assertThat(search("수제버거", Map.of())).containsExactly(pizza);
        getAs(USER_A, "/api/v1/search/interpret?q=" + "수제버거").andExpect(jsonPath("$.vector").value(false));

        FAIL_STATUS.set(503);
        assertThat(search("떡볶", Map.of())).containsExactly(snack); // stored tag, no model needed
        assertThat(search("아무도 모르는 말", Map.of())).isEmpty();
    }

    @Test
    void embeddingFailureStillStoresTagsAndProviderFailuresAreRetriedThenFail() throws Exception {
        long kept = confirmedVisit(USER_A, "embed-fails", 1, "2026-08-02", null, null).get("id").asLong();
        EMBED_FAIL_STATUS.set(404);
        assertThat(tagging.runOnce()).isTrue();
        assertThat(queue(kept, "status")).isEqualTo("DONE");
        assertThat(tags(kept)).containsExactly("바다");
        assertThat(storedVector(kept)).isNull();
        EMBED_FAIL_STATUS.set(0);

        long id = confirmedVisit(USER_A, "failing", 1, "2026-08-03", null, null).get("id").asLong();
        FAIL_STATUS.set(500);
        assertThat(tagging.runOnce()).isTrue();
        assertThat(queue(id, "status")).isEqualTo("QUEUED");
        assertThat(queue(id, "attempts")).isEqualTo("1");
        assertThat(nextAttemptAt(id)).isAfter(now().plusSeconds(3)).isBefore(now().plusSeconds(6));
        assertThat(tagging.runOnce()).isFalse();

        makeDue(id);
        assertThat(tagging.runOnce()).isTrue();
        assertThat(queue(id, "attempts")).isEqualTo("2");
        assertThat(nextAttemptAt(id)).isAfter(now().plusSeconds(50));

        makeDue(id);
        INDEX_OUTPUT.set("{\"tags\": [\"바"); // broken output also counts as a provider failure
        FAIL_STATUS.set(0);
        assertThat(tagging.runOnce()).isTrue();
        assertThat(queue(id, "attempts")).isEqualTo("3");
        assertThat(queue(id, "status")).isEqualTo("FAILED");
        assertThat(tags(id)).isEmpty();
        makeDue(id);
        assertThat(tagging.runOnce()).isFalse();
    }

    @Test
    void existingVisitsAreBackfilledAndVisitsWithNothingToReadAreSkipped() throws Exception {
        long legacy = confirmedVisit(USER_A, "legacy", 1, "2026-08-02", null, null).get("id").asLong();
        long empty = confirmedVisit(USER_B, "no-photos", 1, "2026-08-02", null, null).get("id").asLong();
        jdbc.sql("DELETE FROM visit_tagging").update();
        jdbc.sql("UPDATE photo SET thumbnail_key = 'missing/none.jpg' WHERE id IN "
                + "(SELECT photo_id FROM visit_photo WHERE visit_id = :v)").param("v", empty).update();

        assertThat(tagging.runOnce()).isTrue();
        assertThat(tagging.runOnce()).isTrue();
        assertThat(tagging.runOnce()).isFalse();
        assertThat(queue(legacy, "status")).isEqualTo("DONE");
        assertThat(queue(empty, "status")).isEqualTo("SKIPPED");
        assertThat(tags(empty)).isEmpty();
        assertThat(REQUESTS).hasSize(1);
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
        index(morning, null, "모래사장");
        jdbc.sql("UPDATE visit_search_doc SET description = '해 질 녘 파도가 부서지는 해변' WHERE visit_id = :v")
                .param("v", morning).update();
        JOURNAL_OUTPUT.set(MAPPER.writeValueAsString(Map.of("title", "가".repeat(55), "body", "나".repeat(1300))));

        JsonNode draft = json(postJson(USER_A, "/api/v1/journals/2026-08-05/draft", Map.of())
                .andExpect(status().isOk()));
        assertThat(draft.get("title").asText()).hasSize(20);
        assertThat(draft.get("body").asText()).hasSize(150);
        assertThat(draft.size()).isEqualTo(2);

        Recorded call = REQUESTS.get(REQUESTS.size() - 1);
        assertThat(call.apiKey()).isEqualTo(KEY);
        assertThat(call.json().path("store").asBoolean(true)).isFalse();
        String prompt = call.json().at("/input/0/text").asText();
        assertThat(call.body()).doesNotContain("김비밀친구").doesNotContain("draft-");
        assertThat(prompt).contains("\"withCompanion\":true", "합성 해변", "09:00", "19:30", "모래사장", "파도 소리가 컸다",
                "맑음", "평온함", "\"rating\":5", "해 질 녘 파도가 부서지는 해변");
        assertThat(prompt.indexOf("09:00")).isLessThan(prompt.indexOf("19:30"));
        assertThat(prompt).doesNotContain("12:00");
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
    void journalDraftWithoutVisitsUsesTheFormMoodAndKeywords() throws Exception {
        JOURNAL_OUTPUT.set(MAPPER.writeValueAsString(Map.of("title", "집콕", "body", "감기로 하루 종일 쉬었다.")));
        JsonNode draft = json(postJson(USER_A, "/api/v1/journals/2026-03-02/draft",
                Map.of("mood", "TIRED", "keywords", "감기, 집콕")).andExpect(status().isOk()));
        assertThat(draft.get("body").asText()).isEqualTo("감기로 하루 종일 쉬었다.");
        String prompt = REQUESTS.get(REQUESTS.size() - 1).json().at("/input/0/text").asText();
        assertThat(prompt).contains("감기, 집콕", "피곤함", "\"visits\":[]");

        postJson(USER_A, "/api/v1/journals/2026-03-02/draft", Map.of("mood", "TIRED"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("NO_VISITS"));
        postJson(USER_A, "/api/v1/journals/2026-03-02/draft", Map.of("mood", "HUNGRY", "keywords", "감기"))
                .andExpect(status().isBadRequest());
        postJson(USER_A, "/api/v1/journals/2026-03-02/draft", Map.of("keywords", "가".repeat(51)))
                .andExpect(status().isBadRequest());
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

    /** Stores an index as the worker would: tags, and the fake embedding of {@code document} when given. */
    private void index(long visitId, String document, String... tags) {
        jdbc.sql("UPDATE visit_tagging SET status = 'DONE' WHERE visit_id = :v").param("v", visitId).update();
        for (String tag : tags) {
            jdbc.sql("INSERT INTO visit_search_tag (visit_id, tag) VALUES (:v, :t)")
                    .param("v", visitId).param("t", tag).update();
        }
        jdbc.sql("""
                        INSERT INTO visit_search_doc (visit_id, description, embedding_model, embedding, updated_at)
                        VALUES (:v, NULL, :m, :e, :now)
                        """)
                .param("v", visitId)
                .param("m", document == null ? null : EMBEDDING_MODEL, java.sql.Types.VARCHAR)
                .param("e", document == null ? null : Vectors.toBytes(unit(fakeEmbedding(document))), java.sql.Types.BLOB)
                .param("now", now()).update();
    }

    private List<Long> search(String q, Map<String, String> params) throws Exception {
        var request = as(USER_A, get("/api/v1/visits/page")).param("q", q);
        params.forEach(request::param);
        return ids(json(mvc.perform(request).andExpect(status().isOk())).get("items"));
    }

    private List<String> tags(long visitId) {
        return jdbc.sql("SELECT tag FROM visit_search_tag WHERE visit_id = :v ORDER BY tag")
                .param("v", visitId).query(String.class).list();
    }

    private float[] storedVector(long visitId) {
        byte[] bytes = jdbc.sql("SELECT embedding FROM visit_search_doc WHERE visit_id = :v").param("v", visitId)
                .query((rs, n) -> rs.getBytes(1)).optional().orElse(null);
        return Vectors.fromBytes(bytes);
    }

    private void journal(long userId, String date, String title) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("version", null);
        request.put("title", title);
        request.put("mood", "CALM");
        mvc.perform(as(userId, put("/api/v1/journals/" + date)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request))).andExpect(status().isCreated());
    }

    private String queue(long visitId, String column) {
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

    /** One dimension per concept (count of its words in the text) plus a small shared component. */
    private static float[] fakeEmbedding(String text) {
        float[] vector = new float[CONCEPTS.size() + 1];
        for (int i = 0; i < CONCEPTS.size(); i++) {
            for (String word : CONCEPTS.get(i)) {
                if (text.contains(word)) {
                    vector[i] += 1;
                }
            }
        }
        vector[CONCEPTS.size()] = 0.1f;
        return vector;
    }

    private static float[] unit(float[] vector) {
        double norm = 0;
        for (float value : vector) {
            norm += value * value;
        }
        float[] result = new float[vector.length];
        for (int i = 0; i < vector.length; i++) {
            result[i] = (float) (vector[i] / Math.sqrt(norm));
        }
        return result;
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
                    JsonNode properties = request.at("/response_format/properties");
                    String output = properties.has("title") ? JOURNAL_OUTPUT.get()
                            : properties.has("tags") ? INDEX_OUTPUT.get() : QUERY_OUTPUT.get();
                    respond(exchange, Map.of("status", "completed", "steps", List.of(
                            Map.of("type", "thought", "signature", "synthetic"),
                            Map.of("type", "model_output", "content", List.of(Map.of("type", "text", "text", output))))));
                }
            });
            server.createContext("/embed", exchange -> {
                try (exchange) {
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    EMBEDS.add(new Recorded(exchange.getRequestHeaders().getFirst("x-goog-api-key"), body));
                    int failure = EMBED_FAIL_STATUS.get();
                    if (failure != 0) {
                        exchange.sendResponseHeaders(failure, -1);
                        return;
                    }
                    String text = MAPPER.readTree(body).at("/content/parts/0/text").asText();
                    List<Float> values = new ArrayList<>();
                    for (float value : fakeEmbedding(text)) {
                        values.add(value * 3); // not unit length: the client normalizes
                    }
                    respond(exchange, Map.of("embedding", Map.of("values", values)));
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, Object body) throws IOException {
        byte[] response = MAPPER.writeValueAsBytes(body);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
    }
}
