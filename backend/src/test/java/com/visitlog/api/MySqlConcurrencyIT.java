package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.photo.PhotoStorage;

/**
 * Races that depend on InnoDB locking and REPEATABLE READ, which H2 does not reproduce.
 * Each scenario repeats because a single run may not hit the interesting interleaving.
 */
@Import(MySqlContainerConfig.class)
class MySqlConcurrencyIT extends ApiTestSupport {

    @Autowired
    PhotoStorage storage;

    @RepeatedTest(10)
    void concurrentConfirmsCreateOneVisit() throws Exception {
        JsonNode upload = upload(USER_A, "confirm-race", jpegs("c-", 2));
        long draftId = upload.get("draftIds").get(0).asLong();
        int version = setDate(draftId);

        List<MvcResult> results = runTogether(Collections.nCopies(10, () -> confirm(draftId, version)));

        assertThat(statuses(results)).containsExactlyInAnyOrder(201, 200, 200, 200, 200, 200, 200, 200, 200, 200);
        long visitId = jdbc.sql("SELECT id FROM visit").query(Long.class).single();
        for (MvcResult result : results) {
            assertThat(json(result).get("id").asLong()).isEqualTo(visitId);
        }
        assertThat(countRows("SELECT COUNT(*) FROM visit_photo")).isEqualTo(2);
    }

    @RepeatedTest(10)
    void concurrentUploadsWithSameKeyCreateOneBatch() throws Exception {
        MockMultipartFile[] files = jpegs("u-", 2);
        long filesBefore = storedFiles();

        List<MvcResult> results = runTogether(Collections.nCopies(6,
                () -> uploadRaw(USER_A, "upload-race", files).andReturn()));

        assertThat(statuses(results)).containsExactlyInAnyOrder(202, 200, 200, 200, 200, 200);
        long batchId = jdbc.sql("SELECT id FROM upload_batch").query(Long.class).single();
        List<Long> photoIds = jdbc.sql("SELECT id FROM photo ORDER BY upload_order").query(Long.class).list();
        assertThat(photoIds).hasSize(2);
        for (MvcResult result : results) {
            JsonNode body = json(result);
            assertThat(body.get("batchId").asLong()).isEqualTo(batchId);
            assertThat(ids(body.get("accepted"))).isEqualTo(photoIds);
        }
        assertThat(countRows("SELECT COUNT(*) FROM analysis_job")).isEqualTo(1);
        assertThat(countRows("SELECT COUNT(*) FROM visit_draft")).isZero();
        analysisProcessor.process(analysisJobs.claim().orElseThrow());
        assertThat(countRows("SELECT COUNT(*) FROM visit_draft")).isEqualTo(1);
        assertThat(countRows("SELECT COUNT(*) FROM draft_photo")).isEqualTo(2);
        // Losing requests remove their files: only the winner's original and thumbnail per photo remain.
        assertThat(storedFiles() - filesBefore).isEqualTo(4);
    }

    @RepeatedTest(20)
    void confirmAndMoveRaceHasExactlyOneWinner() throws Exception {
        JsonNode upload = upload(USER_A, "move-race", jpegs("m-", 2));
        long batchId = upload.get("batchId").asLong();
        long source = upload.get("draftIds").get(0).asLong();
        long movedPhoto = ids(upload.get("accepted")).get(1);
        long target = json(postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts", Map.of())
                .andExpect(status().isCreated())).get("id").asLong();
        int version = setDate(source);

        List<MvcResult> results = runTogether(List.of(
                () -> confirm(source, version),
                () -> postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts/move",
                        Map.of("photoIds", List.of(movedPhoto), "targetDraftId", target, "targetVersion", 0))
                        .andReturn()));

        List<Integer> statuses = statuses(results);
        long movedTo = jdbc.sql("SELECT draft_id FROM draft_photo WHERE photo_id = :p").param("p", movedPhoto)
                .query(Long.class).single();
        String sourceStatus = jdbc.sql("SELECT status FROM visit_draft WHERE id = :id").param("id", source)
                .query(String.class).single();
        if (statuses.get(0) == 201) {
            assertThat(statuses.get(1)).isEqualTo(409);
            assertThat(json(results.get(1)).get("code").asText()).isIn("DRAFT_CONFIRMED", "VERSION_CONFLICT");
            assertThat(movedTo).isEqualTo(source);
            assertThat(sourceStatus).isEqualTo("CONFIRMED");
            assertThat(countRows("SELECT COUNT(*) FROM visit")).isEqualTo(1);
            assertThat(countRows("SELECT COUNT(*) FROM visit_photo")).isEqualTo(2);
        } else {
            assertThat(statuses).containsExactly(409, 200);
            assertThat(json(results.get(0)).get("code").asText()).isEqualTo("VERSION_CONFLICT");
            assertThat(movedTo).isEqualTo(target);
            assertThat(sourceStatus).isEqualTo("OPEN");
            assertThat(countRows("SELECT COUNT(*) FROM visit")).isZero();
            assertThat(countRows("SELECT COUNT(*) FROM visit_photo")).isZero();
        }
    }

    @RepeatedTest(10)
    void concurrentEditsOfOneVersionHaveExactlyOneWinner() throws Exception {
        long visitId = confirmedVisit(USER_A, "edit-race", 1, "2026-03-10", null, null).get("id").asLong();
        List<Callable<MvcResult>> requests = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String note = "edit-" + i;
            requests.add(() -> patchJson(USER_A, "/api/v1/visits/" + visitId,
                    draftEdit(0, "2026-03-11", null, null, null, note)).andReturn());
        }

        List<MvcResult> results = runTogether(requests);

        assertThat(statuses(results)).containsExactlyInAnyOrder(200, 409, 409, 409, 409, 409, 409, 409);
        int winner = statuses(results).indexOf(200);
        JsonNode current = json(getAs(USER_A, "/api/v1/visits/" + visitId));
        assertThat(current.get("note").asText()).isEqualTo("edit-" + winner);
        assertThat(current.get("version").asInt()).isEqualTo(1);
        assertThat(json(results.get(winner))).isEqualTo(current);
    }

    @RepeatedTest(20)
    void editAndDeleteRaceHasExactlyOneWinner() throws Exception {
        long visitId = confirmedVisit(USER_A, "delete-race", 2, "2026-03-10", null, null).get("id").asLong();

        List<MvcResult> results = runTogether(List.of(
                () -> patchJson(USER_A, "/api/v1/visits/" + visitId,
                        draftEdit(0, "2026-03-10", null, null, null, "edited")).andReturn(),
                () -> deleteVisit(USER_A, visitId, 0).andReturn()));

        List<Integer> statuses = statuses(results);
        if (statuses.get(1) == 204) {
            assertThat(statuses.get(0)).isEqualTo(404);
            for (String table : List.of("visit", "visit_photo", "visit_draft", "draft_photo", "photo")) {
                assertThat(countRows("SELECT COUNT(*) FROM " + table)).as(table).isZero();
            }
        } else {
            assertThat(statuses).containsExactly(200, 409);
            assertThat(json(results.get(1)).get("code").asText()).isEqualTo("VERSION_CONFLICT");
            assertThat(countRows("SELECT COUNT(*) FROM visit_photo")).isEqualTo(2);
            assertThat(countRows("SELECT COUNT(*) FROM photo")).isEqualTo(2);
        }
    }

    @RepeatedTest(10)
    void concurrentDeletesSucceedOnce() throws Exception {
        long visitId = confirmedVisit(USER_A, "double-delete", 1, "2026-03-10", null, null).get("id").asLong();

        List<MvcResult> results = runTogether(Collections.nCopies(5, () -> deleteVisit(USER_A, visitId, 0).andReturn()));

        assertThat(statuses(results)).containsExactlyInAnyOrder(204, 404, 404, 404, 404);
        assertThat(countRows("SELECT COUNT(*) FROM photo")).isZero();
    }

    // ------------------------------------------------------------- helpers

    private int setDate(long draftId) throws Exception {
        return json(patchJson(USER_A, "/api/v1/drafts/" + draftId,
                draftEdit(0, "2026-03-10", null, null, null, null)).andExpect(status().isOk()))
                .get("version").asInt();
    }

    private MvcResult confirm(long draftId, int version) throws Exception {
        return postJson(USER_A, "/api/v1/drafts/" + draftId + "/confirm", Map.of("version", version)).andReturn();
    }

    /** Releases all requests at once, each on its own thread, and returns results in request order. */
    private static List<MvcResult> runTogether(List<Callable<MvcResult>> requests) throws Exception {
        CyclicBarrier start = new CyclicBarrier(requests.size());
        ExecutorService pool = Executors.newFixedThreadPool(requests.size());
        try {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (Callable<MvcResult> request : requests) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return request.call();
                }));
            }
            List<MvcResult> results = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<Integer> statuses(List<MvcResult> results) {
        return results.stream().map(result -> result.getResponse().getStatus()).toList();
    }

    private long storedFiles() throws IOException {
        Path root = storage.root();
        if (!Files.exists(root)) {
            return 0;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile).count();
        }
    }
}
