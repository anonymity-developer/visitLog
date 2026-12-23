package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.photo.PhotoStorage;

/** PUT /visits/{id}/photos keeps, drops, adds and reorders the photos of a confirmed visit. */
class VisitPhotoEditTest extends ApiTestSupport {

    @Autowired
    PhotoStorage storage;

    @Test
    void addsRemovesAndReordersWithTheChosenCoverFirst() throws Exception {
        JsonNode visit = confirmedVisit(USER_A, "edit", 3, "2026-05-01", "12:00", null);
        long visitId = visit.get("id").asLong();
        List<Long> before = ids(visit.get("photos"));
        long a = before.get(0), b = before.get(1), c = before.get(2);
        String removedThumb = thumbnailKey(b);
        jdbc.sql("UPDATE visit_tagging SET status = 'DONE' WHERE visit_id = :v").param("v", visitId).update();

        JsonNode edited = json(replace(USER_A, visitId, 0, List.of(String.valueOf(c), "new:0", String.valueOf(a)),
                photo("added.jpg", jpeg(800, 600, Color.ORANGE))).andExpect(status().isOk()));

        List<Long> after = ids(edited.get("photos"));
        assertThat(after).hasSize(3);
        assertThat(after.get(0)).isEqualTo(c);
        assertThat(after.get(2)).isEqualTo(a);
        long added = after.get(1);
        assertThat(added).isNotIn(a, b, c);
        assertThat(edited.get("version").asInt()).isEqualTo(1);
        assertThat(edited.get("localDate").asText()).isEqualTo("2026-05-01");
        assertThat(edited.get("localTime").asText()).isEqualTo("12:00");

        // The dropped photo is gone with its files; the new one sits in the same batch and the confirmed draft.
        assertThat(countRows("SELECT COUNT(*) FROM photo WHERE id = " + b)).isZero();
        assertThat(storage.exists(removedThumb)).isFalse();
        assertThat(storage.exists(thumbnailKey(added))).isTrue();
        assertThat(countRows("SELECT COUNT(*) FROM draft_photo dp JOIN visit v ON v.source_draft_id = dp.draft_id "
                + "WHERE v.id = " + visitId + " AND dp.photo_id = " + added)).isEqualTo(1);
        assertThat(countRows("SELECT COUNT(*) FROM photo p JOIN photo o ON o.batch_id = p.batch_id "
                + "WHERE p.id = " + added + " AND o.id = " + a)).isEqualTo(1);
        // Photos changed, so the AI search index is built again.
        assertThat(jdbc.sql("SELECT status FROM visit_tagging WHERE visit_id = :v").param("v", visitId)
                .query(String.class).single()).isEqualTo("QUEUED");

        // The next field edit uses the new version.
        patchJson(USER_A, "/api/v1/visits/" + visitId, draftEdit(0, "2026-05-01", null, null, null, "메모"))
                .andExpect(status().isConflict());
        patchJson(USER_A, "/api/v1/visits/" + visitId, draftEdit(1, "2026-05-01", null, null, null, "메모"))
                .andExpect(status().isOk());
        assertThat(ids(json(getAs(USER_A, "/api/v1/visits/" + visitId)).get("photos"))).containsExactly(c, added, a);
    }

    @Test
    void reorderOnlyMovesTheCoverWithoutTouchingFiles() throws Exception {
        JsonNode visit = confirmedVisit(USER_A, "cover", 2, "2026-05-01", null, null);
        long visitId = visit.get("id").asLong();
        List<Long> before = ids(visit.get("photos"));

        JsonNode edited = json(replace(USER_A, visitId, 0, List.of(String.valueOf(before.get(1)),
                String.valueOf(before.get(0)))).andExpect(status().isOk()));

        assertThat(ids(edited.get("photos"))).containsExactly(before.get(1), before.get(0));
        assertThat(countRows("SELECT COUNT(*) FROM photo")).isEqualTo(2);
        JsonNode recent = json(getAs(USER_A, "/api/v1/visits/recent").andExpect(status().isOk()));
        assertThat(recent.get(0).get("coverThumbnailUrl").asText())
                .isEqualTo("/api/v1/photos/" + before.get(1) + "/thumbnail");
    }

    @Test
    void addedPhotosStayOutOfReanalysisAndTheUploadList() throws Exception {
        JsonNode visit = confirmedVisit(USER_A, "stay", 1, "2026-05-01", null, null);
        long visitId = visit.get("id").asLong();
        long kept = ids(visit.get("photos")).get(0);
        long batch = jdbc.sql("SELECT batch_id FROM photo WHERE id = :p").param("p", kept).query(Long.class).single();
        replace(USER_A, visitId, 0, List.of(String.valueOf(kept), "new:0"),
                photo("more.jpg", jpeg(700, 500, Color.GREEN))).andExpect(status().isOk());

        assertThat(json(getAs(USER_A, "/api/v1/uploads"))).isEmpty();
        postJson(USER_A, "/api/v1/uploads/" + batch + "/analysis", Map.of()).andExpect(status().isAccepted());
        analysisProcessor.process(analysisJobs.claim().orElseThrow());

        assertThat(countRows("SELECT COUNT(*) FROM visit_draft WHERE status = 'OPEN'")).isZero();
        assertThat(ids(json(getAs(USER_A, "/api/v1/visits/" + visitId)).get("photos"))).hasSize(2);
        assertThat(json(getAs(USER_A, "/api/v1/uploads"))).isEmpty();
    }

    @Test
    void rejectsEmptyTooManyForeignAndMismatchedOrders() throws Exception {
        JsonNode visit = confirmedVisit(USER_A, "rules", 2, "2026-05-01", null, null);
        long visitId = visit.get("id").asLong();
        List<Long> own = ids(visit.get("photos"));
        long foreign = ids(confirmedVisit(USER_A, "other", 1, "2026-05-02", null, null).get("photos")).get(0);
        long filesBefore = storedFiles();

        replace(USER_A, visitId, 0, List.of()).andExpect(status().isBadRequest());
        List<String> eleven = new ArrayList<>();
        own.forEach(id -> eleven.add(String.valueOf(id)));
        for (int i = 0; i < 9; i++) {
            eleven.add("new:" + i);
        }
        replace(USER_A, visitId, 0, eleven, jpegs("many-", 9)).andExpect(status().isBadRequest());
        replace(USER_A, visitId, 0, List.of(String.valueOf(foreign))).andExpect(status().isBadRequest());
        replace(USER_A, visitId, 0, List.of(String.valueOf(own.get(0)), String.valueOf(own.get(0))))
                .andExpect(status().isBadRequest());
        // A new file that the order does not place is refused, as is an order slot with no file.
        replace(USER_A, visitId, 0, List.of(String.valueOf(own.get(0))), jpegs("unused-", 1))
                .andExpect(status().isBadRequest());
        replace(USER_A, visitId, 0, List.of("new:0")).andExpect(status().isBadRequest());
        replace(USER_A, visitId, 0, List.of("abc")).andExpect(status().isBadRequest());
        // A file that is not an image rejects the whole request.
        replace(USER_A, visitId, 0, List.of(String.valueOf(own.get(0)), "new:0"),
                new MockMultipartFile("photos", "note.jpg", "image/jpeg", "not an image".getBytes()))
                .andExpect(status().isBadRequest());

        assertThat(ids(json(getAs(USER_A, "/api/v1/visits/" + visitId)).get("photos"))).isEqualTo(own);
        assertThat(storedFiles()).isEqualTo(filesBefore);
    }

    @Test
    void staleVersionIsAConflictAndOtherUsersGetNotFound() throws Exception {
        JsonNode visit = confirmedVisit(USER_A, "guard", 2, "2026-05-01", null, null);
        long visitId = visit.get("id").asLong();
        List<String> order = ids(visit.get("photos")).stream().map(String::valueOf).toList();
        long filesBefore = storedFiles();

        List<String> withNew = new ArrayList<>(order);
        withNew.add("new:0");
        replace(USER_A, visitId, 5, withNew, jpegs("late-", 1)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
        replace(USER_B, visitId, 0, order).andExpect(status().isNotFound());
        replace(USER_A, visitId, null, order).andExpect(status().isBadRequest());

        assertThat(storedFiles()).isEqualTo(filesBefore);
        assertThat(json(getAs(USER_A, "/api/v1/visits/" + visitId)).get("version").asInt()).isZero();
    }

    private ResultActions replace(long userId, long visitId, Integer version, List<String> order,
                                  MockMultipartFile... files) throws Exception {
        MockMultipartHttpServletRequestBuilder builder = multipart(HttpMethod.PUT, "/api/v1/visits/" + visitId + "/photos");
        for (MockMultipartFile file : files) {
            builder.file(file);
        }
        if (version != null) {
            builder.param("version", String.valueOf(version));
        }
        if (!order.isEmpty()) {
            builder.param("order", order.toArray(String[]::new));
        }
        return mvc.perform(as(userId, builder));
    }

    private String thumbnailKey(long photoId) {
        return jdbc.sql("SELECT thumbnail_key FROM photo WHERE id = :p").param("p", photoId).query(String.class).single();
    }

    private long storedFiles() throws Exception {
        try (var paths = java.nio.file.Files.walk(storage.root())) {
            return paths.filter(java.nio.file.Files::isRegularFile).count();
        }
    }
}
