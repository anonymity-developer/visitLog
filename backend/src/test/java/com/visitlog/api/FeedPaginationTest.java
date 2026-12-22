package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.fasterxml.jackson.databind.JsonNode;

class FeedPaginationTest extends ApiTestSupport {

    private static final String VISITS = "/api/v1/visits/page";
    private static final String JOURNALS = "/api/v1/journals/page";

    @BeforeEach
    void cleanJournals() {
        jdbc.sql("DELETE FROM day_journal").update();
    }

    @Test
    void visitsSeekInBothDirectionsAcrossDatesTimesTiesAndUnknownValues() throws Exception {
        long first = visit(USER_A, "first", "2026-04-01", "20:00");
        long sameA = visit(USER_A, "same-a", "2026-04-02", "10:30");
        long sameB = visit(USER_A, "same-b", "2026-04-02", "10:30");
        long morning = visit(USER_A, "morning", "2026-04-02", "08:00");
        long undatedTimed = visit(USER_A, "undated-time", null, "13:00");
        long undated = visit(USER_A, "undated", null, null);
        long untimed = visit(USER_A, "untimed", "2026-04-02", null);
        visit(USER_B, "private", "2026-04-03", "11:00");

        assertThat(ids(readAll(VISITS, Map.of("order", "newest", "limit", "1"))))
                .containsExactly(sameB, sameA, morning, untimed, first, undatedTimed, undated);
        assertThat(ids(readAll(VISITS, Map.of("order", "oldest", "limit", "2"))))
                .containsExactly(first, morning, sameA, sameB, untimed, undatedTimed, undated);
        assertThat(ids(readAll(VISITS, Map.of("dates", "unknown", "limit", "1"))))
                .containsExactly(undatedTimed, undated);
        assertThat(ids(readAll(VISITS, Map.of("from", "2026-04-02", "to", "2026-04-02", "limit", "2"))))
                .containsExactly(sameB, sameA, morning, untimed);
        getAs(USER_A, VISITS + "?dates=unknown&from=2026-04-01").andExpect(status().isBadRequest());

        String cursor = json(getAs(USER_A, VISITS + "?limit=1").andExpect(status().isOk())).get("nextCursor").asText();
        getAs(USER_B, VISITS + "?cursor=" + cursor).andExpect(status().isBadRequest());
        getAs(USER_A, VISITS + "?order=oldest&cursor=" + cursor).andExpect(status().isBadRequest());
        getAs(USER_A, VISITS + "?dates=unknown&cursor=" + cursor).andExpect(status().isBadRequest());
        getAs(USER_A, JOURNALS + "?cursor=" + cursor).andExpect(status().isBadRequest());

        assertThat(ids(json(getAs(USER_A, "/api/v1/visits").andExpect(status().isOk()))))
                .containsExactly(first, morning, sameA, sameB, untimed, undatedTimed, undated);
    }

    @Test
    void journalPagesUseLocalDateAndRespectBoundsAndOwnership() throws Exception {
        journal(USER_A, "2026-03-02");
        journal(USER_A, "2026-03-01");
        journal(USER_A, "2026-03-04");
        journal(USER_B, "2026-03-03");
        assertThat(readAll(JOURNALS, Map.of("limit", "1")))
                .extracting(day -> day.get("localDate").asText())
                .containsExactly("2026-03-04", "2026-03-02", "2026-03-01");
        assertThat(readAll(JOURNALS, Map.of("limit", "1", "order", "oldest", "from", "2026-03-02", "to", "2026-03-04")))
                .extracting(day -> day.get("localDate").asText())
                .containsExactly("2026-03-02", "2026-03-04");
    }

    @Test
    void invalidPagingInputsAreBadRequestsAndEmptyPagesHaveNullCursor() throws Exception {
        for (String path : List.of(VISITS, JOURNALS)) {
            for (String query : List.of("limit=0", "limit=51", "limit=", "order=other", "cursor=", "cursor=invalid")) {
                getAs(USER_A, path + "?" + query).andExpect(status().isBadRequest());
            }
            JsonNode page = json(getAs(USER_A, path).andExpect(status().isOk()));
            assertThat(page.get("items").isEmpty()).isTrue();
            assertThat(page.get("nextCursor").isNull()).isTrue();
        }
    }

    private static List<Long> ids(List<JsonNode> items) {
        return items.stream().map(item -> item.get("id").asLong()).toList();
    }

    private long visit(long user, String key, String date, String time) throws Exception {
        return confirmedVisit(user, key, 1, date, time, null).get("id").asLong();
    }

    private void journal(long user, String date) throws Exception {
        mvc.perform(as(user, put("/api/v1/journals/" + date))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Test journal\",\"mood\":\"CALM\"}"))
                .andExpect(status().isCreated());
    }

    private List<JsonNode> readAll(String path, Map<String, String> params) throws Exception {
        List<JsonNode> result = new ArrayList<>();
        String next = null;
        for (int pageCount = 0; pageCount < 10; pageCount++) {
            var request = as(USER_A, get(path));
            params.forEach(request::param);
            if (next != null) {
                request.param("cursor", next);
            }
            JsonNode response = json(mvc.perform(request).andExpect(status().isOk()));
            response.get("items").forEach(result::add);
            JsonNode cursor = response.get("nextCursor");
            if (cursor.isNull()) {
                return result;
            }
            next = cursor.asText();
        }
        throw new AssertionError("The feed did not finish within ten pages");
    }
}
