package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.photo.PhotoStorage;

/** GET /uploads lists only uploads that still need the user; DELETE /uploads/{id} throws away what is unconfirmed. */
class UploadListDiscardTest extends ApiTestSupport {

    @Autowired
    PhotoStorage storage;

    @Test
    void listShowsOnlyUploadsWithUnconfirmedPhotosOrRunningAnalysis() throws Exception {
        // Fully confirmed: drops out.
        confirmedVisit(USER_A, "done", 2, "2026-05-01", null, null);
        // Confirmed one draft, one left open: stays with the open photo only.
        JsonNode mixed = upload(USER_A, "mixed", jpegs("mixed-", 3));
        long mixedBatch = mixed.get("batchId").asLong();
        List<Long> mixedPhotos = ids(mixed.get("accepted"));
        long draft = mixed.get("draftIds").get(0).asLong();
        long open = json(postJson(USER_A, "/api/v1/uploads/" + mixedBatch + "/drafts", Map.of())).get("id").asLong();
        postJson(USER_A, "/api/v1/uploads/" + mixedBatch + "/drafts/move",
                Map.of("photoIds", List.of(mixedPhotos.get(2)), "targetDraftId", open, "targetVersion", 0))
                .andExpect(status().isOk());
        patchJson(USER_A, "/api/v1/drafts/" + draft, draftEdit(1, "2026-05-02", null, null, null, null))
                .andExpect(status().isOk());
        postJson(USER_A, "/api/v1/drafts/" + draft + "/confirm", Map.of("version", 2)).andExpect(status().isCreated());
        // Untouched drafts: stays.
        long fresh = upload(USER_A, "fresh", jpegs("fresh-", 5)).get("batchId").asLong();
        // Another user's upload never shows.
        upload(USER_B, "other", jpegs("other-", 1));

        JsonNode list = json(getAs(USER_A, "/api/v1/uploads").andExpect(status().isOk()));
        assertThat(batchIds(list)).containsExactly(fresh, mixedBatch);
        JsonNode first = list.get(0);
        assertThat(first.get("status").asText()).isEqualTo("READY");
        assertThat(first.get("photoCount").asInt()).isEqualTo(5);
        assertThat(first.get("pendingPhotoCount").asInt()).isEqualTo(5);
        assertThat(first.get("openDraftCount").asInt()).isEqualTo(1);
        assertThat(first.get("thumbnailUrls")).hasSize(4);
        JsonNode second = list.get(1);
        assertThat(second.get("photoCount").asInt()).isEqualTo(3);
        assertThat(second.get("pendingPhotoCount").asInt()).isEqualTo(1);
        assertThat(second.get("openDraftCount").asInt()).isEqualTo(1);
        assertThat(second.get("thumbnailUrls").get(0).asText())
                .isEqualTo("/api/v1/photos/" + mixedPhotos.get(2) + "/thumbnail");
    }

    @Test
    void runningAnalysisIsListedAndCannotBeDiscarded() throws Exception {
        long batch = json(uploadRaw(USER_A, "running", jpegs("run-", 2)).andExpect(status().isAccepted()))
                .get("batchId").asLong();

        JsonNode list = json(getAs(USER_A, "/api/v1/uploads").andExpect(status().isOk()));
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("status").asText()).isEqualTo("QUEUED");

        discard(USER_A, batch).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ANALYSIS_ACTIVE"));
        assertThat(countRows("SELECT COUNT(*) FROM photo")).isEqualTo(2);
    }

    @Test
    void discardRemovesOpenDraftsAndUnconfirmedPhotosButKeepsConfirmedVisits() throws Exception {
        JsonNode upload = upload(USER_A, "half", jpegs("half-", 3));
        long batch = upload.get("batchId").asLong();
        List<Long> photos = ids(upload.get("accepted"));
        long draft = upload.get("draftIds").get(0).asLong();
        long open = json(postJson(USER_A, "/api/v1/uploads/" + batch + "/drafts", Map.of())).get("id").asLong();
        postJson(USER_A, "/api/v1/uploads/" + batch + "/drafts/move",
                Map.of("photoIds", List.of(photos.get(1), photos.get(2)), "targetDraftId", open, "targetVersion", 0))
                .andExpect(status().isOk());
        patchJson(USER_A, "/api/v1/drafts/" + draft, draftEdit(1, "2026-05-03", null, null, null, null))
                .andExpect(status().isOk());
        long visit = json(postJson(USER_A, "/api/v1/drafts/" + draft + "/confirm", Map.of("version", 2))
                .andExpect(status().isCreated())).get("id").asLong();
        List<String> doomed = jdbc.sql("SELECT storage_key, thumbnail_key FROM photo WHERE id IN (:ids)")
                .param("ids", photos.subList(1, 3))
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2))).list()
                .stream().flatMap(List::stream).toList();
        assertThat(doomed).hasSize(4).allMatch(storage::exists);

        discard(USER_B, batch).andExpect(status().isNotFound());
        discard(USER_A, batch).andExpect(status().isNoContent());

        assertThat(doomed).noneMatch(storage::exists);
        JsonNode drafts = json(getAs(USER_A, "/api/v1/uploads/" + batch + "/drafts"));
        assertThat(drafts).hasSize(1);
        assertThat(drafts.get(0).get("id").asLong()).isEqualTo(draft);
        assertThat(countRows("SELECT COUNT(*) FROM visit_draft WHERE id = " + open)).isZero();
        getAs(USER_A, "/api/v1/visits/" + visit).andExpect(status().isOk())
                .andExpect(jsonPath("$.photos.length()").value(1));
        getAs(USER_A, "/api/v1/photos/" + photos.get(0) + "/thumbnail").andExpect(status().isOk());
        getAs(USER_A, "/api/v1/uploads/" + batch).andExpect(status().isOk())
                .andExpect(jsonPath("$.photoCount").value(1))
                .andExpect(jsonPath("$.openDraftCount").value(0));
        assertThat(json(getAs(USER_A, "/api/v1/uploads"))).isEmpty();

        // Discarding again has nothing left to remove; a missing batch is 404.
        discard(USER_A, batch).andExpect(status().isNoContent());
        discard(USER_A, batch + 1000).andExpect(status().isNotFound());
    }

    @Test
    void discardingAnUploadWithNothingConfirmedEmptiesIt() throws Exception {
        long batch = upload(USER_A, "all", jpegs("all-", 2)).get("batchId").asLong();

        discard(USER_A, batch).andExpect(status().isNoContent());

        assertThat(countRows("SELECT COUNT(*) FROM photo")).isZero();
        assertThat(countRows("SELECT COUNT(*) FROM visit_draft")).isZero();
        assertThat(json(getAs(USER_A, "/api/v1/uploads"))).isEmpty();
        getAs(USER_A, "/api/v1/uploads/" + batch).andExpect(status().isOk()).andExpect(jsonPath("$.photoCount").value(0));
    }

    private ResultActions discard(long userId, long batchId) throws Exception {
        return mvc.perform(as(userId, delete("/api/v1/uploads/" + batchId)));
    }

    private static List<Long> batchIds(JsonNode list) {
        List<Long> ids = new ArrayList<>();
        list.forEach(item -> ids.add(item.get("batchId").asLong()));
        return ids;
    }
}
