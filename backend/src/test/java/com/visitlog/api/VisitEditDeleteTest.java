package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.photo.PhotoStorage;

/** PATCH/DELETE of confirmed visits, visits with an unknown date, and their effect on timeline and map. */
class VisitEditDeleteTest extends ApiTestSupport {

    @Autowired
    PhotoStorage storage;

    @Test
    void editIsReflectedInTimelineMapAndConfirmedDraft() throws Exception {
        long cafe = createPlace(USER_A, "합성 카페", 37.5, 127.0).get("id").asLong();
        long museum = createPlace(USER_A, "합성 전시관", 35.1, 129.0).get("id").asLong();
        JsonNode visit = confirmedVisit(USER_A, "edit", 2, "2026-05-01", "10:00", cafe);
        long id = visit.get("id").asLong();
        assertThat(visit.get("version").asInt()).isZero();

        JsonNode edited = json(patchJson(USER_A, "/api/v1/visits/" + id,
                draftEdit(0, "2026-05-03", "18:30", museum, " 친구 ", "메모")).andExpect(status().isOk()));
        assertThat(edited.get("version").asInt()).isEqualTo(1);
        assertThat(edited.get("companion").asText()).isEqualTo("친구");
        assertThat(edited.get("photos")).hasSize(2);
        assertThat(json(getAs(USER_A, "/api/v1/visits/" + id))).isEqualTo(edited);

        String newDay = "?from=2026-05-03&to=2026-05-03";
        String oldDay = "?from=2026-05-01&to=2026-05-01";
        assertThat(ids(json(getAs(USER_A, "/api/v1/visits" + newDay)))).containsExactly(id);
        JsonNode pins = json(getAs(USER_A, "/api/v1/visits/map" + newDay));
        assertThat(pins).hasSize(1);
        assertThat(pins.get(0).get("place").get("id").asLong()).isEqualTo(museum);
        assertThat(json(getAs(USER_A, "/api/v1/visits" + oldDay))).isEmpty();
        assertThat(json(getAs(USER_A, "/api/v1/visits/map" + oldDay))).isEmpty();

        // The confirmed draft card shows the visit's current values, not the ones it was confirmed with.
        JsonNode draft = json(getAs(USER_A, "/api/v1/uploads/" + batchOf(visit) + "/drafts")).get(0);
        assertThat(draft.get("localDate").asText()).isEqualTo("2026-05-03");
        assertThat(draft.get("place").get("id").asLong()).isEqualTo(museum);
        assertThat(draft.get("companion").asText()).isEqualTo("친구");
        assertThat(draft.get("visitId").asLong()).isEqualTo(id);

        // The date is required; null clears every other field.
        patchJson(USER_A, "/api/v1/visits/" + id, draftEdit(1, null, null, null, null, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION"));
        JsonNode cleared = json(patchJson(USER_A, "/api/v1/visits/" + id, draftEdit(1, "2026-05-03", null, null, null, null))
                .andExpect(status().isOk()));
        assertThat(cleared.get("localDate").asText()).isEqualTo("2026-05-03");
        for (String field : List.of("localTime", "place", "companion", "note")) {
            assertThat(cleared.get(field).isNull()).as(field).isTrue();
        }
    }

    @Test
    void staleVersionsConflictAndChangeNothing() throws Exception {
        long id = confirmedVisit(USER_A, "stale", 1, "2026-05-01", null, null).get("id").asLong();
        patchJson(USER_A, "/api/v1/visits/" + id, draftEdit(0, "2026-05-02", null, null, null, "먼저"))
                .andExpect(status().isOk());

        patchJson(USER_A, "/api/v1/visits/" + id, draftEdit(0, "2026-05-09", null, null, null, "나중"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        deleteVisit(USER_A, id, 0)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        JsonNode current = json(getAs(USER_A, "/api/v1/visits/" + id).andExpect(status().isOk()));
        assertThat(current.get("note").asText()).isEqualTo("먼저");
        assertThat(current.get("version").asInt()).isEqualTo(1);
        assertThat(current.get("photos")).hasSize(1);
    }

    @Test
    void malformedRequestsAre400AndMissingVisitsAre404() throws Exception {
        long id = confirmedVisit(USER_A, "bad", 1, "2026-05-01", null, null).get("id").asLong();
        String path = "/api/v1/visits/" + id;
        patchJson(USER_A, path, Map.of("localDate", "2026-05-02")).andExpect(status().isBadRequest());
        patchJson(USER_A, path, draftEdit(0, "2026-02-30", null, null, null, null)).andExpect(status().isBadRequest());
        patchJson(USER_A, path, draftEdit(0, null, null, null, null, null)).andExpect(status().isBadRequest());
        patchJson(USER_A, path, draftEdit(0, "2026-05-02", "25:00", null, null, null)).andExpect(status().isBadRequest());
        patchJson(USER_A, path, draftEdit(0, "2026-05-02", null, null, "가".repeat(101), null))
                .andExpect(status().isBadRequest());
        mvc.perform(as(USER_A, delete(path))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        patchJson(USER_A, path, draftEdit(0, "2026-05-02", null, 999_999L, null, null)).andExpect(status().isNotFound());
        patchJson(USER_A, "/api/v1/visits/999999", draftEdit(0, "2026-05-02", null, null, null, null))
                .andExpect(status().isNotFound());
        deleteVisit(USER_A, 999_999, 0).andExpect(status().isNotFound());
        assertThat(json(getAs(USER_A, path)).get("version").asInt()).isZero();
    }

    @Test
    void unknownDateIsListedLastAndExcludedByAnyDateFilter() throws Exception {
        long place = createPlace(USER_A, "합성 공원", 37.5, 127.0).get("id").asLong();
        long undated = confirmedVisit(USER_A, "undated", 1, null, "09:00", place).get("id").asLong();
        long dated = confirmedVisit(USER_A, "dated", 1, "2026-05-01", null, place).get("id").asLong();

        assertThat(ids(json(getAs(USER_A, "/api/v1/visits")))).containsExactly(dated, undated);
        JsonNode pin = json(getAs(USER_A, "/api/v1/visits/map")).get(0);
        assertThat(ids(pin.get("visits"))).containsExactly(dated, undated);
        assertThat(pin.get("visits").get(1).get("localDate").isNull()).isTrue();
        assertThat(pin.get("visits").get(1).get("localTime").asText()).isEqualTo("09:00");

        for (String filter : List.of("?from=2000-01-01", "?to=2099-12-31", "?from=2026-05-01&to=2026-05-01")) {
            assertThat(ids(json(getAs(USER_A, "/api/v1/visits" + filter)))).containsExactly(dated);
            assertThat(ids(json(getAs(USER_A, "/api/v1/visits/map" + filter)).get(0).get("visits")))
                    .containsExactly(dated);
        }
    }

    @Test
    void deleteRemovesVisitDraftPhotosAndFilesButNothingElse() throws Exception {
        long place = createPlace(USER_A, "합성 식당", 37.5, 127.0).get("id").asLong();
        long other = confirmedVisit(USER_A, "keep", 1, "2026-05-01", null, place).get("id").asLong();
        List<String> keptKeys = storedKeys();

        // Two drafts in one batch: only the one behind the deleted visit goes away.
        MockMultipartFile[] files = jpegs("del-", 3);
        JsonNode upload = upload(USER_A, "del", files);
        long batch = upload.get("batchId").asLong();
        long draft = upload.get("draftIds").get(0).asLong();
        List<Long> photos = ids(upload.get("accepted"));
        long open = json(postJson(USER_A, "/api/v1/uploads/" + batch + "/drafts", Map.of())).get("id").asLong();
        postJson(USER_A, "/api/v1/uploads/" + batch + "/drafts/move",
                Map.of("photoIds", List.of(photos.get(2)), "targetDraftId", open, "targetVersion", 0))
                .andExpect(status().isOk());
        patchJson(USER_A, "/api/v1/drafts/" + draft, draftEdit(1, "2026-05-01", null, null, null, null))
                .andExpect(status().isOk());
        JsonNode visit = json(postJson(USER_A, "/api/v1/drafts/" + draft + "/confirm", Map.of("version", 2))
                .andExpect(status().isCreated()));
        long id = visit.get("id").asLong();
        List<String> doomed = jdbc.sql("SELECT storage_key, thumbnail_key FROM photo WHERE id IN (:ids)")
                .param("ids", photos.subList(0, 2))
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2))).list()
                .stream().flatMap(List::stream).toList();
        assertThat(doomed).hasSize(4).allMatch(storage::exists);

        deleteVisit(USER_A, id, 0).andExpect(status().isNoContent());

        deleteVisit(USER_A, id, 0).andExpect(status().isNotFound());
        getAs(USER_A, "/api/v1/visits/" + id).andExpect(status().isNotFound());
        getAs(USER_A, "/api/v1/photos/" + photos.get(0) + "/thumbnail").andExpect(status().isNotFound());
        postJson(USER_A, "/api/v1/drafts/" + draft + "/confirm", Map.of("version", 1))
                .andExpect(status().isNotFound());
        assertThat(ids(json(getAs(USER_A, "/api/v1/visits")))).containsExactly(other);
        assertThat(json(getAs(USER_A, "/api/v1/visits/map")).get(0).get("visitCount").asInt()).isEqualTo(1);
        assertThat(doomed).noneMatch(storage::exists);

        assertThat(keptKeys).hasSize(2).allMatch(storage::exists);
        assertThat(ids(json(getAs(USER_A, "/api/v1/places")))).containsExactly(place);
        getAs(USER_A, "/api/v1/photos/" + photos.get(2) + "/thumbnail").andExpect(status().isOk());

        // A late retry of the same upload returns what is left instead of restoring deleted photos.
        JsonNode replay = json(uploadRaw(USER_A, "del", files).andExpect(status().isOk()));
        assertThat(ids(replay.get("accepted"))).containsExactly(photos.get(2));
        assertThat(ids(replay.get("draftIds"))).containsExactly(open);
    }

    private long batchOf(JsonNode visit) {
        return jdbc.sql("SELECT batch_id FROM visit_draft WHERE id = :id")
                .param("id", visit.get("sourceDraftId").asLong()).query(Long.class).single();
    }

    private List<String> storedKeys() {
        return jdbc.sql("SELECT storage_key, thumbnail_key FROM photo")
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2))).list()
                .stream().flatMap(List::stream).toList();
    }
}
