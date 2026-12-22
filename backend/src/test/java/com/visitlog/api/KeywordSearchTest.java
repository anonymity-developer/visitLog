package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.ai.VisitTagging;

/** Keyword editing, queueing and search with AI turned off (the default): dictionary and text matching only. */
class KeywordSearchTest extends ApiTestSupport {

    private static final String VISITS = "/api/v1/visits/page";
    private static final String JOURNALS = "/api/v1/journals/page";

    @Autowired
    VisitTagging tagging;

    @BeforeEach
    void cleanJournals() {
        jdbc.sql("DELETE FROM day_journal").update();
    }

    @Test
    void confirmationQueuesClassificationThatWaitsWhileAiIsOff() throws Exception {
        JsonNode visit = confirmedVisit(USER_A, "queued", 1, "2026-06-01", null, null);
        assertThat(visit.get("keywordStatus").asText()).isEqualTo("QUEUED");
        assertThat(visit.get("keywords").isArray()).isTrue();
        assertThat(visit.get("keywords").isEmpty()).isTrue();

        assertThat(tagging.runOnce()).isFalse();
        assertThat(jdbc.sql("SELECT status FROM visit_tagging WHERE visit_id = :v")
                .param("v", visit.get("id").asLong()).query(String.class).single()).isEqualTo("QUEUED");

        jdbc.sql("DELETE FROM visit_tagging").update();
        JsonNode legacy = json(getAs(USER_A, "/api/v1/visits/" + visit.get("id").asLong()).andExpect(status().isOk()));
        assertThat(legacy.get("keywordStatus").isNull()).isTrue();

        getAs(USER_A, "/api/v1/ai/capabilities").andExpect(status().isOk())
                .andExpect(jsonPath("$.keywords").value(false)).andExpect(jsonPath("$.journalDraft").value(false));
        postJson(USER_A, "/api/v1/visits/" + visit.get("id").asLong() + "/keywords/retag", Map.of())
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("AI_DISABLED"));
        postJson(USER_A, "/api/v1/journals/2026-06-01/draft", Map.of())
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("AI_DISABLED"));
    }

    @Test
    void userKeywordsAreValidatedVersionedAndOwned() throws Exception {
        JsonNode visit = confirmedVisit(USER_A, "edit", 1, "2026-06-02", null, null);
        long id = visit.get("id").asLong();
        int version = visit.get("version").asInt();

        putKeywords(USER_A, id, version, List.of("sea", "cafe", "pet", "bar")).andExpect(status().isBadRequest());
        putKeywords(USER_A, id, version, List.of("sea", "sea")).andExpect(status().isBadRequest());
        putKeywords(USER_A, id, version, List.of("spaceship")).andExpect(status().isBadRequest());
        putKeywords(USER_A, id, null, List.of("sea")).andExpect(status().isBadRequest());
        putKeywords(USER_B, id, version, List.of("sea")).andExpect(status().isNotFound());
        putKeywords(USER_A, 999_999L, 0, List.of("sea")).andExpect(status().isNotFound());

        JsonNode saved = json(putKeywords(USER_A, id, version, List.of("sea", "cafe")).andExpect(status().isOk()));
        assertThat(saved.get("version").asInt()).isEqualTo(version + 1);
        assertThat(saved.get("keywordStatus").asText()).isEqualTo("SKIPPED");
        assertThat(codes(saved)).containsExactly("cafe", "sea");
        assertThat(saved.at("/keywords/0/source").asText()).isEqualTo("USER");

        putKeywords(USER_A, id, version, List.of("pet")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        JsonNode cleared = json(putKeywords(USER_A, id, version + 1, List.of()).andExpect(status().isOk()));
        assertThat(cleared.get("keywords").isEmpty()).isTrue();
        assertThat(cleared.get("keywordStatus").asText()).isEqualTo("SKIPPED");
        getAs(USER_B, "/api/v1/visits/" + id).andExpect(status().isNotFound());

        // Deleting the visit removes its keyword and queue rows.
        deleteVisit(USER_A, id, cleared.get("version").asInt()).andExpect(status().isNoContent());
        assertThat(countRows("SELECT COUNT(*) FROM visit_tagging")).isZero();
    }

    @Test
    void visitSearchCombinesTextAndDictionaryKeywords() throws Exception {
        long alpha = createPlace(USER_A, "알파", null, null).get("id").asLong();
        long beta = createPlace(USER_A, "베타", null, null).get("id").asLong();
        long cafeA = tagged(confirmedVisit(USER_A, "cafe-a", 1, "2026-06-03", "10:00", alpha), List.of("cafe"));
        long mountain = tagged(confirmedVisit(USER_A, "mountain", 1, "2026-06-04", "10:00", beta), List.of("mountain"));
        long cafeUndated = tagged(confirmedVisit(USER_A, "cafe-undated", 1, null, null, null), List.of("cafe"));
        edit(mountain, null, "100% 만족");
        edit(cafeA, null, "좋았다");
        edit(cafeUndated, "가나다", null);
        tagged(confirmedVisit(USER_B, "other-user", 1, "2026-06-03", null, null), List.of("cafe"));

        assertThat(search(VISITS, "카페", Map.of())).containsExactly(cafeA, cafeUndated);
        assertThat(search(VISITS, "부산", Map.of())).isEmpty();
        assertThat(search(VISITS, "산", Map.of())).containsExactly(mountain);
        assertThat(search(VISITS, "%", Map.of())).containsExactly(mountain);
        assertThat(search(VISITS, "_", Map.of())).isEmpty();
        assertThat(search(VISITS, "베타", Map.of())).containsExactly(mountain);
        assertThat(search(VISITS, "나다", Map.of())).containsExactly(cafeUndated);
        assertThat(search(VISITS, "  카페  ", Map.of("dates", "unknown"))).containsExactly(cafeUndated);
        assertThat(search(VISITS, "카페", Map.of("from", "2026-06-01", "to", "2026-06-30"))).containsExactly(cafeA);
        assertThat(search(VISITS, "카페", Map.of("order", "oldest"))).containsExactly(cafeA, cafeUndated);
        assertThat(search(VISITS, "", Map.of())).hasSize(3);

        JsonNode first = json(getAs(USER_A, VISITS + "?limit=1&q=" + "카페").andExpect(status().isOk()));
        String cursor = first.get("nextCursor").asText();
        getAs(USER_A, VISITS + "?limit=1&q=" + "산" + "&cursor=" + cursor).andExpect(status().isBadRequest());
        getAs(USER_A, VISITS + "?limit=1&cursor=" + cursor).andExpect(status().isBadRequest());
        getAs(USER_A, VISITS + "?limit=1&q=" + "카페" + "&cursor=" + cursor).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(cafeUndated));

        getAs(USER_A, VISITS + "?q=" + "가".repeat(51)).andExpect(status().isBadRequest());
        getAs(USER_A, JOURNALS + "?q=" + "가".repeat(51)).andExpect(status().isBadRequest());

        getAs(USER_A, "/api/v1/search/interpret?q=" + "바다 산").andExpect(status().isOk())
                .andExpect(jsonPath("$.keywords[0]").value("sea")).andExpect(jsonPath("$.keywords[1]").value("mountain"));
        getAs(USER_A, "/api/v1/search/interpret?q=" + "부산").andExpect(status().isOk())
                .andExpect(jsonPath("$.keywords").isEmpty());
        getAs(USER_A, "/api/v1/search/interpret?q=" + "가".repeat(51)).andExpect(status().isBadRequest());
    }

    @Test
    void journalSearchMatchesTextOrKeywordsOfThatDaysVisits() throws Exception {
        journal(USER_A, "2026-07-01", "제주 카페 투어", "바다도 봤다");
        journal(USER_A, "2026-07-02", "평범한 날", "그냥 걸었다");
        journal(USER_A, "2026-07-03", "쉼", null);
        journal(USER_B, "2026-07-02", "남의 일기", null);
        tagged(confirmedVisit(USER_A, "sea-day", 1, "2026-07-02", null, null), List.of("sea"));
        tagged(confirmedVisit(USER_B, "sea-day-b", 1, "2026-07-03", null, null), List.of("sea"));

        assertThat(journalDates("바다", Map.of())).containsExactly("2026-07-02", "2026-07-01");
        assertThat(journalDates("카페", Map.of())).containsExactly("2026-07-01");
        assertThat(journalDates("걸었", Map.of())).containsExactly("2026-07-02");
        assertThat(journalDates("바다", Map.of("from", "2026-07-03"))).isEmpty();

        JsonNode first = json(getAs(USER_A, JOURNALS + "?limit=1&q=" + "바다").andExpect(status().isOk()));
        assertThat(first.at("/items/0/localDate").asText()).isEqualTo("2026-07-02");
        String cursor = first.get("nextCursor").asText();
        getAs(USER_A, JOURNALS + "?limit=1&cursor=" + cursor).andExpect(status().isBadRequest());
        getAs(USER_A, JOURNALS + "?limit=1&q=" + "바다" + "&cursor=" + cursor).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].localDate").value("2026-07-01"))
                .andExpect(jsonPath("$.nextCursor").isEmpty());
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions putKeywords(long userId, long visitId, Integer version, List<String> keywords) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version);
        body.put("keywords", keywords);
        return mvc.perform(as(userId, put("/api/v1/visits/" + visitId + "/keywords"))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)));
    }

    private long tagged(JsonNode visit, List<String> keywords) throws Exception {
        long id = visit.get("id").asLong();
        long owner = jdbc.sql("SELECT user_id FROM visit WHERE id = :id").param("id", id).query(Long.class).single();
        putKeywords(owner, id, visit.get("version").asInt(), keywords).andExpect(status().isOk());
        return id;
    }

    private void edit(long visitId, String companion, String note) {
        jdbc.sql("UPDATE visit SET companion = :c, note = :n WHERE id = :id")
                .param("c", companion, java.sql.Types.VARCHAR).param("n", note, java.sql.Types.VARCHAR)
                .param("id", visitId).update();
    }

    private void journal(long userId, String date, String title, String body) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("version", null);
        request.put("title", title);
        request.put("body", body);
        request.put("mood", "CALM");
        mvc.perform(as(userId, put("/api/v1/journals/" + date)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request))).andExpect(status().isCreated());
    }

    private List<Long> search(String path, String q, Map<String, String> params) throws Exception {
        var request = as(USER_A, get(path)).param("q", q);
        params.forEach(request::param);
        return ids(json(mvc.perform(request).andExpect(status().isOk())).get("items"));
    }

    private List<String> journalDates(String q, Map<String, String> params) throws Exception {
        var request = as(USER_A, get(JOURNALS)).param("q", q);
        params.forEach(request::param);
        List<String> dates = new ArrayList<>();
        json(mvc.perform(request).andExpect(status().isOk())).get("items")
                .forEach(item -> dates.add(item.get("localDate").asText()));
        return dates;
    }

    private static List<String> codes(JsonNode visit) {
        List<String> codes = new ArrayList<>();
        visit.get("keywords").forEach(k -> codes.add(k.get("code").asText()));
        return codes;
    }

}
