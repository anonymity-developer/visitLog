package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.analysis.AnalysisJobs.Claim;

class AnalysisJobTest extends ApiTestSupport {
    @Test
    void expiredExecutionCannotUpdateProgressOrPublishAfterAnotherWorkerClaims() throws Exception {
        JsonNode upload = json(uploadRaw(USER_A, "lease", jpegs("l-", 2)).andExpect(status().isAccepted()));
        long batchId = upload.get("batchId").asLong();
        String path = "/api/v1/uploads/" + batchId;
        assertThat(upload.get("draftIds")).isEmpty();
        assertThat(json(getAs(USER_A, path)).get("status").asText()).isEqualTo("QUEUED");
        getAs(USER_B, path).andExpect(status().isNotFound());
        postJson(USER_B, path + "/analysis", Map.of()).andExpect(status().isNotFound());
        postJson(USER_A, path + "/analysis", Map.of()).andExpect(status().isConflict());
        postJson(USER_A, path + "/drafts", Map.of()).andExpect(status().isConflict());

        Claim expired = analysisJobs.claim().orElseThrow();
        assertThat(json(getAs(USER_A, path)).get("status").asText()).isEqualTo("RUNNING");
        assertThat(analysisJobs.progress(expired, 1)).isTrue();
        assertThat(json(getAs(USER_A, path)).get("processedPhotoCount").asInt()).isEqualTo(1);
        expire(expired);
        Claim replacement = analysisJobs.claim().orElseThrow();
        assertThat(replacement.id()).isEqualTo(expired.id());
        assertThat(replacement.token()).isNotEqualTo(expired.token());
        assertThat(replacement.attempt()).isEqualTo(2);
        assertThat(analysisJobs.progress(expired, 2)).isFalse();
        assertThat(analysisJobs.complete(expired, List.of(), 0, "[]", () -> {
            throw new AssertionError("Expired worker entered publication");
        })).isFalse();
        analysisJobs.fail(expired);
        analysisProcessor.process(replacement);
        analysisProcessor.process(expired);

        JsonNode batch = json(getAs(USER_A, path));
        assertThat(batch.get("status").asText()).isEqualTo("READY");
        assertThat(batch.get("processedPhotoCount").asInt()).isEqualTo(2);
        assertThat(batch.get("attempts").asInt()).isEqualTo(2);
        assertThat(batch.get("editable").asBoolean()).isTrue();
        assertThat(json(getAs(USER_A, path + "/drafts"))).hasSize(1);
    }

    @Test
    void failedAttemptsStopAndOwnerCanQueueNewRevision() throws Exception {
        JsonNode upload = json(uploadRaw(USER_A, "retry", jpegs("r-", 1)).andExpect(status().isAccepted()));
        String path = "/api/v1/uploads/" + upload.get("batchId").asLong();
        Claim first = analysisJobs.claim().orElseThrow();
        analysisJobs.fail(first);
        assertThat(json(getAs(USER_A, path)).get("status").asText()).isEqualTo("RETRY_WAIT");
        assertThat(analysisJobs.claim()).isEmpty();
        jdbc.sql("UPDATE analysis_job SET available_at = '2000-01-01 00:00:00' WHERE id = :id")
                .param("id", first.id()).update();
        expire(analysisJobs.claim().orElseThrow());
        expire(analysisJobs.claim().orElseThrow());
        assertThat(analysisJobs.claim()).isEmpty();

        JsonNode failure = json(getAs(USER_A, path));
        assertThat(failure.get("status").asText()).isEqualTo("FAILED");
        assertThat(failure.get("attempts").asInt()).isEqualTo(3);
        JsonNode queued = json(postJson(USER_A, path + "/analysis", Map.of()).andExpect(status().isAccepted()));
        assertThat(queued.get("revision").asInt()).isEqualTo(2);
        assertThat(queued.get("editable").asBoolean()).isFalse();
        analysisProcessor.process(analysisJobs.claim().orElseThrow());
        JsonNode ready = json(getAs(USER_A, path));
        assertThat(ready.get("editable").asBoolean()).isTrue();
        assertThat(ready.get("proposedDraftCount").asInt()).isZero();
        assertThat(ready.get("draftCount").asInt()).isEqualTo(1);
    }

    @Test
    void newRevisionPreservesEditedDraftConfirmedVisitAndPhotoAssignments() throws Exception {
        JsonNode upload = upload(USER_A, "reanalyze", jpegs("n-", 2));
        String batchPath = "/api/v1/uploads/" + upload.get("batchId").asLong();
        long sourceId = upload.get("draftIds").get(0).asLong();
        String source = "/api/v1/drafts/" + sourceId;
        long targetId = json(postJson(USER_A, batchPath + "/drafts", Map.of()).andExpect(status().isCreated()))
                .get("id").asLong();
        long photoId = upload.get("accepted").get(0).get("id").asLong();

        postJson(USER_A, batchPath + "/drafts/move",
                Map.of("photoIds", new long[]{photoId}, "targetDraftId", targetId, "targetVersion", 0))
                .andExpect(status().isOk());
        String target = "/api/v1/drafts/" + targetId;
        patchJson(USER_A, target, draftEdit(1, "2026-07-02", "12:30", null, null, "keep open edit"))
                .andExpect(status().isOk());
        patchJson(USER_A, source, draftEdit(1, "2026-07-03", "13:20", null, null, "keep confirmed values"))
                .andExpect(status().isOk());
        long visitId = json(postJson(USER_A, source + "/confirm", Map.of("version", 2))
                .andExpect(status().isCreated())).get("id").asLong();

        String visitPath = "/api/v1/visits/" + visitId;
        JsonNode beforeDrafts = json(getAs(USER_A, batchPath + "/drafts"));
        JsonNode beforeVisit = json(getAs(USER_A, visitPath));
        JsonNode queued = json(postJson(USER_A, batchPath + "/analysis", Map.of()).andExpect(status().isAccepted()));
        assertThat(queued.get("editable").asBoolean()).isTrue();
        analysisProcessor.process(analysisJobs.claim().orElseThrow());
        JsonNode ready = json(getAs(USER_A, batchPath));
        assertThat(ready.get("status").asText()).isEqualTo("READY");
        assertThat(ready.get("proposedDraftCount").asInt()).isEqualTo(1);
        assertThat(json(getAs(USER_A, batchPath + "/drafts"))).isEqualTo(beforeDrafts);
        assertThat(json(getAs(USER_A, visitPath))).isEqualTo(beforeVisit);
    }

    @Test
    void deletionClearsEarlierProposalsAndDiscardsInFlightSnapshot() throws Exception {
        JsonNode upload = upload(USER_A, "remove-proposal", jpegs("d-", 1));
        String batchPath = "/api/v1/uploads/" + upload.get("batchId").asLong();
        String draftPath = "/api/v1/drafts/" + upload.get("draftIds").get(0).asLong();
        patchJson(USER_A, draftPath, draftEdit(0, "2026-07-03", "13:20", null, null, null))
                .andExpect(status().isOk());
        long visitId = json(postJson(USER_A, draftPath + "/confirm", Map.of("version", 1))
                .andExpect(status().isCreated())).get("id").asLong();

        postJson(USER_A, batchPath + "/analysis", Map.of()).andExpect(status().isAccepted());
        analysisProcessor.process(analysisJobs.claim().orElseThrow());
        assertThat(countRows("SELECT COUNT(*) FROM analysis_job WHERE proposal IS NOT NULL")).isEqualTo(1);

        postJson(USER_A, batchPath + "/analysis", Map.of()).andExpect(status().isAccepted());
        Claim inFlight = analysisJobs.claim().orElseThrow();
        deleteVisit(USER_A, visitId, 0).andExpect(status().isNoContent());
        assertThat(analysisJobs.complete(inFlight, ids(upload.get("accepted")), 1, "[]", () -> {
            throw new AssertionError("Reanalysis must not publish canonical drafts");
        })).isTrue();
        assertThat(countRows("SELECT COUNT(*) FROM analysis_job WHERE proposal IS NOT NULL")).isZero();
        assertThat(json(getAs(USER_A, batchPath)).get("proposedDraftCount").asInt()).isZero();
    }

    private void expire(Claim claim) {
        jdbc.sql("UPDATE analysis_job SET lease_until = '2000-01-01 00:00:00' WHERE id = :id")
                .param("id", claim.id()).update();
    }
}
