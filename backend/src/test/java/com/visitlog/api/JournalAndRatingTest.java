package com.visitlog.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

class JournalAndRatingTest extends ApiTestSupport {

    private static final String DAY = "2026-05-02";
    private static final String JOURNAL = "/api/v1/journals/" + DAY;

    @BeforeEach
    void clearJournals() {
        jdbc.sql("DELETE FROM day_journal").update();
    }

    @Test
    void journeyJournalBelongsToItsOwnerAndStaysOnItsOwnDate() throws Exception {
        var entry = objectMapper.createObjectNode().putNull("version").put("mood", "JOYFUL").put("title", "첫 일기")
                .put("body", "하루 기록");
        putJournal(USER_A, entry).andExpect(status().isCreated()).andExpect(jsonPath("$.version").value(0));
        putJournal(USER_A, entry).andExpect(status().isConflict());
        getAs(USER_B, JOURNAL).andExpect(status().isNotFound());
        getAs(USER_A, "/api/v1/journals?from=2026-05-03").andExpect(jsonPath("$.length()").value(0));

        long visit = confirmedVisit(USER_A, "journal-test", 1, DAY, null, null).get("id").asLong();
        patchJson(USER_A, "/api/v1/visits/" + visit, draftEdit(0, "2026-05-03", null, null, null, null))
                .andExpect(status().isOk());
        deleteVisit(USER_A, visit, 1).andExpect(status().isNoContent());
        getAs(USER_A, "/api/v1/journals?to=" + DAY).andExpect(jsonPath("$[0].mood").value("JOYFUL"));

        putJournal(USER_A, Map.of("version", 0, "title", "새 제목", "mood", "LOVED"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        putJournal(USER_B, Map.of("version", 0, "title", "다른 사용자", "mood", "SAD")).andExpect(status().isNotFound());
        mvc.perform(as(USER_A, delete(JOURNAL).param("version", "0"))).andExpect(status().isConflict());
        mvc.perform(as(USER_A, delete(JOURNAL).param("version", "1"))).andExpect(status().isNoContent());
    }

    @Test
    void journalRequiresATitleAndAMoodButNotABody() throws Exception {
        putJournal(USER_A, Map.of("title", " ", "mood", "JOYFUL")).andExpect(status().isBadRequest());
        putJournal(USER_A, Map.of("title", "제목", "mood", "UNKNOWN")).andExpect(status().isBadRequest());
        putJournal(USER_A, Map.of("title", "제목", "body", "감정 없이")).andExpect(status().isBadRequest());
        putJournal(USER_A, Map.of("mood", "SAD", "body", "제목 없이")).andExpect(status().isBadRequest());
        putJournal(USER_A, Map.of("title", "내용 없는 날", "mood", "SAD")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.mood").value("SAD"));
    }

    @Test
    void ratingPersistsThroughConfirmationAndHasExplicitClearSemantics() throws Exception {
        long draft = upload(USER_A, "rating-test", jpegs("rating-test-", 1)).get("draftIds").get(0).asLong();
        String draftPath = "/api/v1/drafts/" + draft;
        var update = draftEdit(0, DAY, null, null, null, "좋았어요");
        update.put("rating", 0);
        patchJson(USER_A, draftPath, update).andExpect(status().isBadRequest());
        update.put("rating", 4);
        patchJson(USER_A, draftPath, update).andExpect(status().isOk()).andExpect(jsonPath("$.rating").value(4));

        patchJson(USER_A, draftPath, draftEdit(1, DAY, null, null, null, "다시 가고 싶어요"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rating").value(4));
        var confirmed = postJson(USER_A, draftPath + "/confirm", Map.of("version", 2))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.rating").value(4));
        String visitPath = "/api/v1/visits/" + json(confirmed).get("id").asLong();
        patchJson(USER_A, visitPath, draftEdit(0, DAY, null, null, null, "수정"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rating").value(4));
        var clear = draftEdit(1, DAY, null, null, null, "수정");
        clear.put("rating", null);
        patchJson(USER_A, visitPath, clear).andExpect(status().isOk())
                .andExpect(result -> org.assertj.core.api.Assertions.assertThat(json(result).get("rating").isNull()).isTrue());
    }

    @Test
    void mapPinsCarryEachVisitRatingForTheOwnerOnly() throws Exception {
        long place = createPlace(USER_A, "별점 지도 공원", 37.51, 127.01).get("id").asLong();
        long rated = confirmedVisit(USER_A, "map-rating-a", 1, DAY, "10:00", place).get("id").asLong();
        confirmedVisit(USER_A, "map-rating-b", 1, DAY, "11:00", place);
        var rate = draftEdit(0, DAY, "10:00", place, null, null);
        rate.put("rating", 5);
        patchJson(USER_A, "/api/v1/visits/" + rated, rate).andExpect(status().isOk());

        getAs(USER_A, "/api/v1/visits/map?from=" + DAY + "&to=" + DAY)
                .andExpect(jsonPath("$[0].visits[0].rating").value(5))
                .andExpect(jsonPath("$[0].visits[1].rating").doesNotExist())
                .andExpect(jsonPath("$[0].place.providerUrl").doesNotExist());
        getAs(USER_B, "/api/v1/visits/map").andExpect(jsonPath("$.length()").value(0));
    }

    private ResultActions putJournal(long user, Object body) throws Exception {
        return mvc.perform(as(user, put(JOURNAL)).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }
}
