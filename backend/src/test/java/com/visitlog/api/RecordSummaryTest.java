package com.visitlog.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** GET /me/summary: all-time places (distinct, known), photos in confirmed visits and journal days, per user. */
class RecordSummaryTest extends ApiTestSupport {

    @BeforeEach
    void clearJournals() {
        jdbc.sql("DELETE FROM day_journal").update();
    }

    @Test
    void countsDistinctPlacesConfirmedPhotosAndJournalsOfTheUserOnly() throws Exception {
        getAs(USER_A, "/api/v1/me/summary").andExpect(status().isOk())
                .andExpect(jsonPath("$.placeCount").value(0))
                .andExpect(jsonPath("$.photoCount").value(0))
                .andExpect(jsonPath("$.journalCount").value(0));

        long cafe = createPlace(USER_A, "합성 카페", 37.5, 127.0).get("id").asLong();
        long park = createPlace(USER_A, "합성 공원", 37.6, 127.1).get("id").asLong();
        confirmedVisit(USER_A, "cafe-1", 2, "2026-05-01", null, cafe);
        confirmedVisit(USER_A, "cafe-2", 1, "2026-05-02", null, cafe);
        confirmedVisit(USER_A, "park", 1, "2026-05-03", null, park);
        confirmedVisit(USER_A, "no-place", 1, "2026-05-04", null, null);
        // An open draft's photos are not counted until confirmed.
        upload(USER_A, "open", jpegs("open-", 3));
        journal(USER_A, "2026-05-01");
        journal(USER_A, "2026-05-09");

        long otherPlace = createPlace(USER_B, "남의 장소", 35.1, 129.0).get("id").asLong();
        confirmedVisit(USER_B, "other", 2, "2026-05-01", null, otherPlace);
        journal(USER_B, "2026-05-01");

        getAs(USER_A, "/api/v1/me/summary").andExpect(status().isOk())
                .andExpect(jsonPath("$.placeCount").value(2))
                .andExpect(jsonPath("$.photoCount").value(5))
                .andExpect(jsonPath("$.journalCount").value(2));
    }

    private void journal(long userId, String date) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", null);
        body.put("mood", "CALM");
        body.put("title", "합성 일기");
        mvc.perform(as(userId, put("/api/v1/journals/" + date)).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated());
    }
}
