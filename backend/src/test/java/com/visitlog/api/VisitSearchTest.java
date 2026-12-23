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

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.ai.VisitTagging;

/**
 * Search with AI turned off (the default): content text and already stored AI tags still match, nothing calls the
 * model, and confirmations and edits queue the visit for indexing until AI is turned on.
 */
class VisitSearchTest extends ApiTestSupport {

    private static final String VISITS = "/api/v1/visits/page";
    private static final String JOURNALS = "/api/v1/journals/page";

    @Autowired
    VisitTagging tagging;

    @BeforeEach
    void cleanJournals() {
        jdbc.sql("DELETE FROM day_journal").update();
    }

    @Test
    void confirmationAndContentEditsQueueIndexingThatWaitsWhileAiIsOff() throws Exception {
        long place = createPlace(USER_A, "합성 식당", null, null).get("id").asLong();
        JsonNode visit = confirmedVisit(USER_A, "queued", 1, "2026-06-01", null, place);
        long id = visit.get("id").asLong();
        assertThat(visit.has("keywords")).isFalse();
        assertThat(queueStatus(id)).isEqualTo("QUEUED");

        assertThat(tagging.runOnce()).isFalse();
        assertThat(queueStatus(id)).isEqualTo("QUEUED");

        // Only the place name and note feed the index, so a rating-only edit does not queue it again.
        jdbc.sql("UPDATE visit_tagging SET status = 'DONE' WHERE visit_id = :v").param("v", id).update();
        Map<String, Object> ratingOnly = draftEdit(0, "2026-06-01", null, place, null, null);
        ratingOnly.put("rating", 4);
        patchJson(USER_A, "/api/v1/visits/" + id, ratingOnly).andExpect(status().isOk());
        assertThat(queueStatus(id)).isEqualTo("DONE");
        patchJson(USER_A, "/api/v1/visits/" + id, draftEdit(1, "2026-06-01", null, place, null, "새 메모"))
                .andExpect(status().isOk());
        assertThat(queueStatus(id)).isEqualTo("QUEUED");

        getAs(USER_A, "/api/v1/ai/capabilities").andExpect(status().isOk())
                .andExpect(jsonPath("$.search").value(false))
                .andExpect(jsonPath("$.vectorSearch").value(false))
                .andExpect(jsonPath("$.journalDraft").value(false));
        getAs(USER_A, "/api/v1/search/interpret?q=" + "햄버거").andExpect(status().isOk())
                .andExpect(jsonPath("$.terms").isEmpty()).andExpect(jsonPath("$.vector").value(false));
        postJson(USER_A, "/api/v1/journals/2026-06-01/draft", Map.of())
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("AI_DISABLED"));
    }

    @Test
    void contentMatchesComeBeforeTagMatchesAndOtherUsersNeverAppear() throws Exception {
        long burgerPlace = createPlace(USER_A, "버거 하우스", null, null).get("id").asLong();
        long plain = createPlace(USER_A, "알파", null, null).get("id").asLong();
        long byName = confirmedVisit(USER_A, "by-name", 1, "2026-06-03", "10:00", burgerPlace).get("id").asLong();
        long byNote = confirmedVisit(USER_A, "by-note", 1, "2026-06-04", "10:00", plain).get("id").asLong();
        long byTag = confirmedVisit(USER_A, "by-tag", 1, "2026-06-05", "10:00", plain).get("id").asLong();
        long byCompanion = confirmedVisit(USER_A, "by-companion", 1, "2026-06-02", null, null).get("id").asLong();
        long undated = confirmedVisit(USER_A, "undated", 1, null, null, null).get("id").asLong();
        long other = confirmedVisit(USER_B, "other-user", 1, "2026-06-03", null, null).get("id").asLong();
        edit(byNote, null, "100% 수제버거");
        edit(byCompanion, "버거왕", null);
        edit(undated, null, "버거");
        edit(other, null, "버거");
        tag(byTag, "버거", "패스트푸드");
        tag(byNote, "버거");

        // Content first (newest first by default), then tags; a visit appears once in its best tier.
        assertThat(search(VISITS, "버거", Map.of())).containsExactly(byNote, byName, byCompanion, undated, byTag);
        assertThat(search(VISITS, "버거", Map.of("order", "oldest")))
                .containsExactly(byCompanion, byName, byNote, undated, byTag);
        assertThat(search(VISITS, "패스트", Map.of())).containsExactly(byTag);
        assertThat(search(VISITS, "%", Map.of())).containsExactly(byNote);
        assertThat(search(VISITS, "_", Map.of())).isEmpty();
        assertThat(search(VISITS, "  버거  ", Map.of("dates", "unknown"))).containsExactly(undated);
        assertThat(search(VISITS, "버거", Map.of("from", "2026-06-04", "to", "2026-06-30")))
                .containsExactly(byNote, byTag);
        assertThat(search(VISITS, "피자", Map.of())).isEmpty();
        assertThat(search(VISITS, "", Map.of())).hasSize(5);

        JsonNode first = json(getAs(USER_A, VISITS + "?limit=2&q=" + "버거").andExpect(status().isOk()));
        assertThat(ids(first.get("items"))).containsExactly(byNote, byName);
        String cursor = first.get("nextCursor").asText();
        getAs(USER_A, VISITS + "?limit=2&q=" + "피자" + "&cursor=" + cursor).andExpect(status().isBadRequest());
        getAs(USER_A, VISITS + "?limit=2&cursor=" + cursor).andExpect(status().isBadRequest());
        JsonNode second = json(getAs(USER_A, VISITS + "?limit=2&q=" + "버거" + "&cursor=" + cursor)
                .andExpect(status().isOk()));
        assertThat(ids(second.get("items"))).containsExactly(byCompanion, undated);
        JsonNode third = json(getAs(USER_A, VISITS + "?limit=2&q=" + "버거" + "&cursor="
                + second.get("nextCursor").asText()).andExpect(status().isOk()));
        assertThat(ids(third.get("items"))).containsExactly(byTag);
        assertThat(third.get("nextCursor").isNull()).isTrue();

        getAs(USER_A, VISITS + "?q=" + "가".repeat(51)).andExpect(status().isBadRequest());
        getAs(USER_A, JOURNALS + "?q=" + "가".repeat(51)).andExpect(status().isBadRequest());
        getAs(USER_A, "/api/v1/search/interpret?q=" + "가".repeat(51)).andExpect(status().isBadRequest());
    }

    @Test
    void journalSearchMatchesTitleAndBody() throws Exception {
        journal(USER_A, "2026-07-01", "제주 카페 투어", "바다도 봤다");
        journal(USER_A, "2026-07-02", "평범한 날", "그냥 바다를 걸었다");
        journal(USER_A, "2026-07-03", "쉼", null);
        journal(USER_B, "2026-07-02", "남의 바다", null);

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

    private String queueStatus(long visitId) {
        return jdbc.sql("SELECT status FROM visit_tagging WHERE visit_id = :v")
                .param("v", visitId).query(String.class).single();
    }

    private void tag(long visitId, String... tags) {
        for (String tag : tags) {
            jdbc.sql("INSERT INTO visit_search_tag (visit_id, tag) VALUES (:v, :t)")
                    .param("v", visitId).param("t", tag).update();
        }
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
}
