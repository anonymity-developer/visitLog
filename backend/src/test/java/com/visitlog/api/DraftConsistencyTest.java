package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.fasterxml.jackson.databind.JsonNode;

/** Scenario 3 (confirm idempotency) and scenario 5 (version conflicts and confirmed-draft guards). */
class DraftConsistencyTest extends ApiTestSupport {

    @Test
    void confirmTwiceReturnsSameVisitWith200AndKeepsOneRow() throws Exception {
        JsonNode upload = upload(USER_A, "confirm-1", jpegs("c-", 2));
        long draftId = upload.get("draftIds").get(0).asLong();
        JsonNode edited = json(patchJson(USER_A, "/api/v1/drafts/" + draftId,
                draftEdit(0, "2026-03-10", "12:00", null, null, null)).andExpect(status().isOk()));
        int version = edited.get("version").asInt();

        JsonNode first = json(postJson(USER_A, "/api/v1/drafts/" + draftId + "/confirm", Map.of("version", version))
                .andExpect(status().isCreated()));
        JsonNode again = json(postJson(USER_A, "/api/v1/drafts/" + draftId + "/confirm", Map.of("version", version))
                .andExpect(status().isOk()));
        // A retry with a stale or unrelated version still returns the existing visit.
        JsonNode stale = json(postJson(USER_A, "/api/v1/drafts/" + draftId + "/confirm", Map.of("version", 999))
                .andExpect(status().isOk()));

        assertThat(again.get("id").asLong()).isEqualTo(first.get("id").asLong());
        assertThat(stale.get("id").asLong()).isEqualTo(first.get("id").asLong());
        assertThat(countRows("SELECT COUNT(*) FROM visit")).isEqualTo(1);
        assertThat(countRows("SELECT COUNT(*) FROM visit_photo")).isEqualTo(2);
        assertThat(first.get("photos")).hasSize(2);
        assertThat(first.get("place").isNull()).isTrue();
    }

    @Test
    void confirmRequiresPhotosAndDate() throws Exception {
        JsonNode upload = upload(USER_A, "confirm-2", jpegs("v-", 1));
        long batchId = upload.get("batchId").asLong();
        long draftId = upload.get("draftIds").get(0).asLong();

        JsonNode empty = json(postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts", Map.of()));
        long emptyId = empty.get("id").asLong();
        patchJson(USER_A, "/api/v1/drafts/" + emptyId, draftEdit(0, "2026-03-11", null, null, null, null))
                .andExpect(status().isOk());
        postJson(USER_A, "/api/v1/drafts/" + emptyId + "/confirm", Map.of("version", 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        assertThat(countRows("SELECT COUNT(*) FROM visit")).isZero();

        postJson(USER_A, "/api/v1/drafts/" + draftId + "/confirm", Map.of("version", 0))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        assertThat(countRows("SELECT COUNT(*) FROM visit")).isZero();

        patchJson(USER_A, "/api/v1/drafts/" + draftId, draftEdit(0, "2026-03-11", null, null, null, null))
                .andExpect(status().isOk());
        JsonNode visit = json(postJson(USER_A, "/api/v1/drafts/" + draftId + "/confirm", Map.of("version", 1))
                .andExpect(status().isCreated()));
        assertThat(visit.get("localDate").asText()).isEqualTo("2026-03-11");
        assertThat(visit.get("localTime").isNull()).isTrue();
        assertThat(visit.get("place").isNull()).isTrue();
    }

    @Test
    void staleVersionsConflictAndConfirmedDraftsAreFrozen() throws Exception {
        JsonNode upload = upload(USER_A, "conflict-1", jpegs("k-", 3));
        long batchId = upload.get("batchId").asLong();
        List<Long> photoIds = ids(upload.get("accepted"));
        long draftId = upload.get("draftIds").get(0).asLong();

        patchJson(USER_A, "/api/v1/drafts/" + draftId, draftEdit(0, "2026-04-01", null, null, null, "a"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        // Second editor still holds version 0.
        patchJson(USER_A, "/api/v1/drafts/" + draftId, draftEdit(0, "2026-04-02", null, null, null, "b"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        assertThat(jdbc.sql("SELECT note FROM visit_draft WHERE id = :id").param("id", draftId)
                .query(String.class).single()).isEqualTo("a");

        long other = json(postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts", Map.of())).get("id").asLong();
        postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts/move",
                Map.of("photoIds", List.of(photoIds.get(2)), "targetDraftId", other, "targetVersion", 5))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        assertThat(countRows("SELECT COUNT(*) FROM draft_photo WHERE draft_id = " + other)).isZero();

        // Moving bumps the source draft too, so the old source version can no longer confirm.
        postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts/move",
                Map.of("photoIds", List.of(photoIds.get(2)), "targetDraftId", other, "targetVersion", 0))
                .andExpect(status().isOk());
        postJson(USER_A, "/api/v1/drafts/" + draftId + "/confirm", Map.of("version", 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        postJson(USER_A, "/api/v1/drafts/" + draftId + "/confirm", Map.of("version", 2))
                .andExpect(status().isCreated());

        // Confirmed drafts cannot be edited, receive photos or give photos away.
        patchJson(USER_A, "/api/v1/drafts/" + draftId, draftEdit(3, "2026-04-03", null, null, null, null))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DRAFT_CONFIRMED"));
        postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts/move",
                Map.of("photoIds", List.of(photoIds.get(0)), "targetDraftId", other, "targetVersion", 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DRAFT_CONFIRMED"));
        postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts/move",
                Map.of("photoIds", List.of(photoIds.get(2)), "targetDraftId", draftId, "targetVersion", 3))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DRAFT_CONFIRMED"));
        mvc.perform(as(USER_A, delete("/api/v1/drafts/" + draftId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DRAFT_CONFIRMED"));
        assertThat(countRows("SELECT COUNT(*) FROM visit_photo")).isEqualTo(2);
    }

    @Test
    void deleteOnlyEmptyOpenDraftsAndRejectMalformedInput() throws Exception {
        JsonNode upload = upload(USER_A, "delete-1", jpegs("d-", 1));
        long batchId = upload.get("batchId").asLong();
        long draftId = upload.get("draftIds").get(0).asLong();
        long empty = json(postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts", Map.of())).get("id").asLong();

        mvc.perform(as(USER_A, delete("/api/v1/drafts/" + draftId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        mvc.perform(as(USER_A, delete("/api/v1/drafts/" + empty)))
                .andExpect(status().isNoContent());
        assertThat(countRows("SELECT COUNT(*) FROM visit_draft")).isEqualTo(1);

        patchJson(USER_A, "/api/v1/drafts/" + draftId, draftEdit(0, "2026-13-01", null, null, null, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        patchJson(USER_A, "/api/v1/drafts/" + draftId, draftEdit(0, "2026-01-01", "25:00", null, null, null))
                .andExpect(status().isBadRequest());
        mvc.perform(as(USER_A, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/v1/drafts/" + draftId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        getAs(USER_A, "/api/v1/visits?from=yesterday").andExpect(status().isBadRequest());
        getAs(USER_A, "/api/v1/visits?from=2026-05-02&to=2026-05-01")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        getAs(USER_A, "/api/v1/visits/map?from=2026-05-02&to=2026-05-01")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        // Only a non-JSON type is acceptable: 406 (the body may be omitted because JSON is not acceptable).
        mvc.perform(as(USER_A, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/visits")).accept(MediaType.TEXT_PLAIN))
                .andExpect(status().isNotAcceptable());
        getAs(USER_A, "/api/v1/visits/abc").andExpect(status().isBadRequest());

        postJson(USER_A, "/api/v1/places", Map.of("name", "반쪽 좌표", "latitude", 37.0))
                .andExpect(status().isBadRequest());
        postJson(USER_A, "/api/v1/places", Map.of("name", "범위 밖", "latitude", 91.0, "longitude", 0.0))
                .andExpect(status().isBadRequest());
        JsonNode noCoords = createPlace(USER_A, "좌표 없음", null, null);
        assertThat(noCoords.get("latitude").isNull()).isTrue();
    }
}
