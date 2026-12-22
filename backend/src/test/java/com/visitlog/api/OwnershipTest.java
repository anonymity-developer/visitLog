package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;

/** Scenario 4: another user's batch, drafts, visits, photos and places are 404 on every path; no header is 401. */
class OwnershipTest extends ApiTestSupport {

    long batchId;
    long draftId;
    long openDraftId;
    long photoId;
    long visitId;
    long placeId;

    @BeforeEach
    void createUserAData() throws Exception {
        JsonNode upload = upload(USER_A, "owner-a", jpegs("a-", 2));
        batchId = upload.get("batchId").asLong();
        draftId = upload.get("draftIds").get(0).asLong();
        List<Long> photos = ids(upload.get("accepted"));
        photoId = photos.get(0);
        placeId = createPlace(USER_A, "A의 장소", 35.1, 129.0).get("id").asLong();

        openDraftId = json(postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts", Map.of())).get("id").asLong();
        postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts/move",
                Map.of("photoIds", List.of(photos.get(1)), "targetDraftId", openDraftId, "targetVersion", 0))
                .andExpect(status().isOk());

        JsonNode edited = json(patchJson(USER_A, "/api/v1/drafts/" + draftId,
                draftEdit(1, "2026-02-01", null, placeId, null, null)).andExpect(status().isOk()));
        visitId = json(postJson(USER_A, "/api/v1/drafts/" + draftId + "/confirm",
                Map.of("version", edited.get("version").asInt())).andExpect(status().isCreated()))
                .get("id").asLong();
    }

    @Test
    void otherUserGets404Everywhere() throws Exception {
        expect404(getAs(USER_B, "/api/v1/uploads/" + batchId));
        expect404(getAs(USER_B, "/api/v1/uploads/" + batchId + "/drafts"));
        expect404(postJson(USER_B, "/api/v1/uploads/" + batchId + "/drafts", Map.of()));
        expect404(postJson(USER_B, "/api/v1/uploads/" + batchId + "/drafts/move",
                Map.of("photoIds", List.of(photoId), "targetDraftId", openDraftId, "targetVersion", 1)));
        expect404(patchJson(USER_B, "/api/v1/drafts/" + openDraftId,
                draftEdit(1, "2026-02-02", null, null, null, null)));
        expect404(postJson(USER_B, "/api/v1/drafts/" + openDraftId + "/confirm", Map.of("version", 1)));
        expect404(postJson(USER_B, "/api/v1/drafts/" + draftId + "/confirm", Map.of("version", 3)));
        expect404(mvc.perform(as(USER_B, delete("/api/v1/drafts/" + openDraftId))));
        expect404(getAs(USER_B, "/api/v1/visits/" + visitId));
        expect404(patchJson(USER_B, "/api/v1/visits/" + visitId, draftEdit(0, "2026-05-02", null, null, null, null)));
        expect404(deleteVisit(USER_B, visitId, 0));
        expect404(getAs(USER_B, "/api/v1/visits?placeId=" + placeId));
        expect404(getAs(USER_B, "/api/v1/photos/" + photoId + "/thumbnail"));
        expect404(mvc.perform(get("/api/v1/photos/" + photoId + "/thumbnail").param("u", "2")));

        assertThat(json(getAs(USER_B, "/api/v1/visits"))).isEmpty();
        assertThat(json(getAs(USER_B, "/api/v1/visits/map"))).isEmpty();
        assertThat(json(getAs(USER_B, "/api/v1/places"))).isEmpty();

        // Nothing of user A changed.
        assertThat(jdbc.sql("SELECT version FROM visit_draft WHERE id = :id").param("id", openDraftId)
                .query(Integer.class).single()).isEqualTo(1);
        assertThat(countRows("SELECT COUNT(*) FROM visit")).isEqualTo(1);
        assertThat(countRows("SELECT COUNT(*) FROM visit_draft")).isEqualTo(2);
    }

    @Test
    void otherUserCannotUseForeignPlacesOrPhotosInOwnDrafts() throws Exception {
        JsonNode upload = upload(USER_B, "owner-b", jpegs("b-", 1));
        long batchB = upload.get("batchId").asLong();
        long draftB = upload.get("draftIds").get(0).asLong();

        expect404(patchJson(USER_B, "/api/v1/drafts/" + draftB,
                draftEdit(0, "2026-02-03", null, placeId, null, null)));
        // User A's photo cannot be pulled into user B's draft, and A's draft is not a valid target for B.
        expect404(postJson(USER_B, "/api/v1/uploads/" + batchB + "/drafts/move",
                Map.of("photoIds", List.of(photoId), "targetDraftId", draftB, "targetVersion", 0)));
        expect404(postJson(USER_B, "/api/v1/uploads/" + batchB + "/drafts/move",
                Map.of("photoIds", List.of(ids(upload.get("accepted")).get(0)), "targetDraftId", openDraftId,
                        "targetVersion", 1)));
        // Nor can A's place be attached to B's confirmed visit.
        long visitB = confirmedVisit(USER_B, "owner-b2", 1, "2026-02-04", null, null).get("id").asLong();
        expect404(patchJson(USER_B, "/api/v1/visits/" + visitB, draftEdit(0, "2026-05-02", null, placeId, null, null)));
        assertThat(json(getAs(USER_B, "/api/v1/visits/" + visitB)).get("version").asInt()).isZero();
        // Same user, but a draft from another batch is not a valid target either.
        expect404(postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts/move",
                Map.of("photoIds", List.of(photoId), "targetDraftId", draftB, "targetVersion", 0)));
    }

    @Test
    void ownerCanReadOwnResources() throws Exception {
        getAs(USER_A, "/api/v1/uploads/" + batchId).andExpect(status().isOk());
        getAs(USER_A, "/api/v1/visits/" + visitId).andExpect(status().isOk());
        getAs(USER_A, "/api/v1/photos/" + photoId + "/thumbnail").andExpect(status().isOk());
        mvc.perform(get("/api/v1/photos/" + photoId + "/thumbnail").param("u", "1")).andExpect(status().isOk());
    }

    @Test
    void missingOrUnknownUserIs401() throws Exception {
        for (String path : List.of("/api/v1/uploads/" + batchId, "/api/v1/visits", "/api/v1/visits/map",
                "/api/v1/places", "/api/v1/visits/" + visitId)) {
            mvc.perform(get(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        }
        mvc.perform(get("/api/v1/visits").header("X-User-Id", "999")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/visits").header("X-User-Id", "abc")).andExpect(status().isUnauthorized());
        // The ?u= fallback is accepted only on the thumbnail path.
        mvc.perform(get("/api/v1/visits").param("u", "1")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/photos/" + photoId + "/thumbnail")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/photos/" + photoId + "/thumbnail").param("u", "999"))
                .andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/places")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isUnauthorized());
        assertThat(countRows("SELECT COUNT(*) FROM place")).isEqualTo(1);
    }

    private static void expect404(ResultActions actions) throws Exception {
        actions.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }
}
