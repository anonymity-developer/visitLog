package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.fasterxml.jackson.databind.JsonNode;

/** Days feed: dates with a visit or a journal. The test DB is shared, so each test reads its own date range. */
class DayFeedTest extends ApiTestSupport {

    private static final String DAYS = "/api/v1/days/page";

    @Test
    void daysJoinVisitsAndJournalsPerDateInBothOrders() throws Exception {
        long morning = confirmedVisit(USER_A, "day-morning", 1, "2031-03-02", "09:00", null).get("id").asLong();
        long evening = confirmedVisit(USER_A, "day-evening", 2, "2031-03-02", "19:30", null).get("id").asLong();
        long untimed = confirmedVisit(USER_A, "day-untimed", 1, "2031-03-02", null, null).get("id").asLong();
        long other = confirmedVisit(USER_A, "day-other", 1, "2031-03-05", "12:00", null).get("id").asLong();
        journal(USER_A, "2031-03-02");
        journal(USER_A, "2031-03-04"); // a day with only a journal
        confirmedVisit(USER_B, "day-private", 1, "2031-03-03", "10:00", null);
        journal(USER_B, "2031-03-03");

        List<JsonNode> newest = readAll("newest", "1");
        assertThat(newest).extracting(day -> day.get("localDate").asText())
                .containsExactly("2031-03-05", "2031-03-04", "2031-03-02");
        assertThat(visitIds(newest.get(0))).containsExactly(other);
        assertThat(newest.get(0).get("journal").isNull()).isTrue();
        assertThat(visitIds(newest.get(1))).isEmpty();
        assertThat(newest.get(1).get("journal").get("title").asText()).isEqualTo("Test journal");
        // Visits of a day come in time order, untimed last, each with its photos.
        assertThat(visitIds(newest.get(2))).containsExactly(morning, evening, untimed);
        assertThat(newest.get(2).get("visits").get(1).get("photos")).hasSize(2);
        assertThat(newest.get(2).get("journal").get("mood").asText()).isEqualTo("CALM");

        assertThat(readAll("oldest", "2")).extracting(day -> day.get("localDate").asText())
                .containsExactly("2031-03-02", "2031-03-04", "2031-03-05");
    }

    @Test
    void invalidCursorsAndRangesAreRejected() throws Exception {
        getAs(USER_A, DAYS + "?cursor=bad!").andExpect(status().isBadRequest());
        getAs(USER_A, DAYS + "?from=2031-02-02&to=2031-02-01").andExpect(status().isBadRequest());
        getAs(USER_A, DAYS + "?limit=0").andExpect(status().isBadRequest());
        // A cursor belongs to its own user and range.
        journal(USER_A, "2031-05-01");
        journal(USER_A, "2031-05-02");
        String cursor = json(getAs(USER_A, DAYS + "?from=2031-05-01&to=2031-05-31&limit=1")
                .andExpect(status().isOk())).get("nextCursor").asText();
        getAs(USER_B, DAYS + "?from=2031-05-01&to=2031-05-31&limit=1&cursor=" + cursor).andExpect(status().isBadRequest());
    }

    private static List<Long> visitIds(JsonNode day) {
        return ids(day.get("visits"));
    }

    private void journal(long user, String date) throws Exception {
        mvc.perform(as(user, put("/api/v1/journals/" + date))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Test journal\",\"mood\":\"CALM\"}"))
                .andExpect(status().isCreated());
    }

    private List<JsonNode> readAll(String order, String limit) throws Exception {
        List<JsonNode> result = new ArrayList<>();
        String next = null;
        for (int page = 0; page < 10; page++) {
            var request = as(USER_A, get(DAYS)).param("order", order).param("limit", limit)
                    .param("from", "2031-03-01").param("to", "2031-03-31");
            if (next != null) {
                request.param("cursor", next);
            }
            JsonNode body = json(mvc.perform(request).andExpect(status().isOk()));
            body.get("items").forEach(result::add);
            if (body.get("nextCursor").isNull()) {
                return result;
            }
            next = body.get("nextCursor").asText();
        }
        throw new AssertionError("too many pages");
    }
}
