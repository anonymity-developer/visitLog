package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.photo.PhotoStorage;

/** Scenario 1: two days of photos -> split drafts -> same place on two dates -> timeline and map. */
class VisitCycleFlowTest extends ApiTestSupport {

    @Autowired
    PhotoStorage storage;

    @Test
    void uploadSplitConfirmAndQueryTimelineAndMap() throws Exception {
        // Upload 6 photos: all land in a single OPEN draft.
        JsonNode upload = upload(USER_A, "flow-1", jpegs("trip-", 6));
        long batchId = upload.get("batchId").asLong();
        List<Long> photoIds = ids(upload.get("accepted"));
        assertThat(photoIds).hasSize(6);
        assertThat(upload.get("rejected")).isEmpty();
        assertThat(upload.get("draftIds")).hasSize(1);
        long firstDraft = upload.get("draftIds").get(0).asLong();
        assertThat(upload.get("accepted").get(0).get("thumbnailUrl").asText())
                .isEqualTo("/api/v1/photos/" + photoIds.get(0) + "/thumbnail");
        assertThat(upload.get("accepted").get(0).get("fileName").asText()).isEqualTo("trip-0.jpg");

        // Originals and thumbnails are on disk under random keys, not the original file name.
        jdbc.sql("SELECT storage_key, thumbnail_key FROM photo").query((rs, n) -> {
            assertThat(rs.getString("storage_key")).startsWith(USER_A + "/").doesNotContain("trip-");
            assertThat(storage.exists(rs.getString("storage_key"))).isTrue();
            assertThat(storage.exists(rs.getString("thumbnail_key"))).isTrue();
            return 0;
        }).list();

        // Create a second, empty draft.
        JsonNode second = json(postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts", Map.of())
                .andExpect(status().isCreated()));
        long secondDraft = second.get("id").asLong();
        assertThat(second.get("photos")).isEmpty();
        assertThat(second.get("status").asText()).isEqualTo("OPEN");
        assertThat(second.get("localDate").isNull()).isTrue();
        assertThat(second.get("visitId").isNull()).isTrue();
        int secondVersion = second.get("version").asInt();

        // Move day-2 photos into the second draft.
        JsonNode moved = json(postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts/move", Map.of(
                "photoIds", photoIds.subList(3, 6),
                "targetDraftId", secondDraft,
                "targetVersion", secondVersion)).andExpect(status().isOk()));
        assertThat(ids(moved)).containsExactly(firstDraft, secondDraft);
        JsonNode d1 = moved.get(0);
        JsonNode d2 = moved.get(1);
        assertThat(ids(d1.get("photos"))).containsExactlyElementsOf(photoIds.subList(0, 3));
        assertThat(ids(d2.get("photos"))).containsExactlyElementsOf(photoIds.subList(3, 6));
        assertThat(d2.get("version").asInt()).isEqualTo(secondVersion + 1);

        // One place with coordinates, assigned to both drafts on different dates.
        long placeId = createPlace(USER_A, "합성 카페", 37.5665, 126.978).get("id").asLong();

        JsonNode e1 = json(patchJson(USER_A, "/api/v1/drafts/" + firstDraft,
                draftEdit(d1.get("version").asInt(), "2026-05-01", "10:30", placeId, null, "첫날"))
                .andExpect(status().isOk()));
        assertThat(e1.get("localTime").asText()).isEqualTo("10:30");
        assertThat(e1.get("place").get("id").asLong()).isEqualTo(placeId);
        assertThat(e1.get("version").asInt()).isEqualTo(d1.get("version").asInt() + 1);
        JsonNode e2 = json(patchJson(USER_A, "/api/v1/drafts/" + secondDraft,
                draftEdit(d2.get("version").asInt(), "2026-05-02", null, placeId, "친구", null))
                .andExpect(status().isOk()));
        assertThat(e2.get("localTime").isNull()).isTrue();

        JsonNode v1 = json(postJson(USER_A, "/api/v1/drafts/" + firstDraft + "/confirm",
                Map.of("version", e1.get("version").asInt())).andExpect(status().isCreated()));
        JsonNode v2 = json(postJson(USER_A, "/api/v1/drafts/" + secondDraft + "/confirm",
                Map.of("version", e2.get("version").asInt())).andExpect(status().isCreated()));
        assertThat(v1.get("sourceDraftId").asLong()).isEqualTo(firstDraft);
        assertThat(v1.get("localDate").asText()).isEqualTo("2026-05-01");
        assertThat(ids(v1.get("photos"))).containsExactlyElementsOf(photoIds.subList(0, 3));

        // Timeline: two cards in date order.
        JsonNode visits = json(getAs(USER_A, "/api/v1/visits").andExpect(status().isOk()));
        assertThat(ids(visits)).containsExactly(v1.get("id").asLong(), v2.get("id").asLong());
        assertThat(visits.get(1).get("companion").asText()).isEqualTo("친구");
        assertThat(visits.get(1).get("localTime").isNull()).isTrue();

        // Map: one pin for the shared place with two visits.
        JsonNode pins = json(getAs(USER_A, "/api/v1/visits/map").andExpect(status().isOk()));
        assertThat(pins).hasSize(1);
        assertThat(pins.get(0).get("place").get("id").asLong()).isEqualTo(placeId);
        assertThat(pins.get(0).get("place").get("latitude").asDouble()).isEqualTo(37.5665);
        assertThat(pins.get(0).get("visitCount").asInt()).isEqualTo(2);
        assertThat(pins.get(0).get("visits").get(0).get("localDate").asText()).isEqualTo("2026-05-01");
        assertThat(pins.get(0).get("visits").get(0).get("coverThumbnailUrl").asText())
                .isEqualTo("/api/v1/photos/" + photoIds.get(0) + "/thumbnail");

        // The same date filter narrows both views.
        JsonNode filtered = json(getAs(USER_A, "/api/v1/visits?from=2026-05-02&to=2026-05-02"));
        assertThat(ids(filtered)).containsExactly(v2.get("id").asLong());
        JsonNode filteredPins = json(getAs(USER_A, "/api/v1/visits/map?from=2026-05-02&to=2026-05-02"));
        assertThat(filteredPins).hasSize(1);
        assertThat(filteredPins.get(0).get("visitCount").asInt()).isEqualTo(1);
        assertThat(json(getAs(USER_A, "/api/v1/visits/map?from=2026-06-01"))).isEmpty();
        assertThat(json(getAs(USER_A, "/api/v1/visits?placeId=" + placeId))).hasSize(2);

        // Drafts now show as confirmed with the visit id; the batch summary agrees.
        JsonNode drafts = json(getAs(USER_A, "/api/v1/uploads/" + batchId + "/drafts"));
        assertThat(drafts.get(0).get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(drafts.get(0).get("visitId").asLong()).isEqualTo(v1.get("id").asLong());
        JsonNode batch = json(getAs(USER_A, "/api/v1/uploads/" + batchId).andExpect(status().isOk()));
        assertThat(batch.get("status").asText()).isEqualTo("READY");
        assertThat(batch.get("photoCount").asInt()).isEqualTo(6);
        assertThat(batch.get("draftCount").asInt()).isEqualTo(2);
        assertThat(batch.get("openDraftCount").asInt()).isZero();
        assertThat(batch.get("createdAt").asText()).endsWith("Z");

        // Visit detail and thumbnail (query-parameter auth for <img>), re-encoded to max 480px.
        getAs(USER_A, "/api/v1/visits/" + v2.get("id").asLong()).andExpect(status().isOk());
        byte[] thumbnail = mvc.perform(get("/api/v1/photos/" + photoIds.get(0) + "/thumbnail").param("u", "1"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                .andReturn().getResponse().getContentAsByteArray();
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(thumbnail));
        assertThat(Math.max(decoded.getWidth(), decoded.getHeight())).isEqualTo(480);
    }

    @Test
    void timelineOrdersUnknownTimeLastWithinTheDay() throws Exception {
        JsonNode upload = upload(USER_A, "order-1", jpegs("o-", 3));
        long batchId = upload.get("batchId").asLong();
        List<Long> photoIds = ids(upload.get("accepted"));
        long d1 = upload.get("draftIds").get(0).asLong();
        long d2 = json(postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts", Map.of())).get("id").asLong();
        long d3 = json(postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts", Map.of())).get("id").asLong();
        postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts/move",
                Map.of("photoIds", List.of(photoIds.get(1)), "targetDraftId", d2, "targetVersion", 0))
                .andExpect(status().isOk());
        postJson(USER_A, "/api/v1/uploads/" + batchId + "/drafts/move",
                Map.of("photoIds", List.of(photoIds.get(2)), "targetDraftId", d3, "targetVersion", 0))
                .andExpect(status().isOk());

        long noTime = confirm(d1, "2026-07-01", null);
        long late = confirm(d2, "2026-07-01", "18:00");
        long early = confirm(d3, "2026-07-01", "08:15");

        JsonNode visits = json(getAs(USER_A, "/api/v1/visits"));
        assertThat(ids(visits)).containsExactly(early, late, noTime);
        // A visit without a place appears in the timeline but not on the map.
        assertThat(visits.get(0).get("place").isNull()).isTrue();
        assertThat(json(getAs(USER_A, "/api/v1/visits/map"))).isEmpty();
    }

    private long confirm(long draftId, String date, String time) throws Exception {
        // Read the draft version through its batch listing.
        long batchId = jdbc.sql("SELECT batch_id FROM visit_draft WHERE id = :id").param("id", draftId)
                .query(Long.class).single();
        int version = 0;
        for (JsonNode d : json(getAs(USER_A, "/api/v1/uploads/" + batchId + "/drafts"))) {
            if (d.get("id").asLong() == draftId) {
                version = d.get("version").asInt();
            }
        }
        JsonNode edited = json(patchJson(USER_A, "/api/v1/drafts/" + draftId,
                draftEdit(version, date, time, null, null, null)).andExpect(status().isOk()));
        return json(postJson(USER_A, "/api/v1/drafts/" + draftId + "/confirm",
                Map.of("version", edited.get("version").asInt())).andExpect(status().isCreated()))
                .get("id").asLong();
    }
}
