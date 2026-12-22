package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.analysis.SyntheticPhoto;

/** Upload -> EXIF -> proposed drafts with evidence, and what happens to them when the user edits. */
class AutoGroupingTest extends ApiTestSupport {

    private static final double LAT = 35.1587;
    private static final double LON = 129.1604;

    private static MockMultipartFile taken(String name, String time, Double lat, Double lon) {
        return photo(name, SyntheticPhoto.of(time, time == null ? null : "+09:00", lat, lon)
                .jpeg(320, 240, new Color(name.hashCode() & 0xFFFFFF)));
    }

    /** Two visits, one crossing midnight, plus photos without GPS or time. Uploaded out of order. */
    private JsonNode uploadMixed(String key) throws Exception {
        return upload(USER_A, key,
                taken("bar-2", "2026:05:02 00:10:00", LAT + 0.01, LON),
                taken("no-gps", "2026:05:01 10:05:00", null, null),
                taken("cafe-2", "2026:05:01 10:20:30", LAT + 0.0002, LON),
                taken("no-time", null, LAT, LON),
                taken("cafe-1", "2026:05:01 10:00:20", LAT, LON),
                taken("bar-1", "2026:05:01 23:50:00", LAT + 0.01, LON));
    }

    private JsonNode drafts(JsonNode upload) throws Exception {
        return json(getAs(USER_A, "/api/v1/uploads/" + upload.get("batchId").asLong() + "/drafts")
                .andExpect(status().isOk()));
    }

    private static List<String> names(JsonNode draft) {
        return draft.get("photos").findValuesAsText("fileName");
    }

    @Test
    void uploadProposesDraftsWithDatesAndEvidence() throws Exception {
        JsonNode upload = uploadMixed("auto-1");
        assertThat(upload.get("accepted").findValuesAsText("fileName")).startsWith("bar-2", "no-gps");
        assertThat(upload.get("accepted").get(0).get("takenAt").asText()).isEqualTo("2026-05-02T00:10:00");
        assertThat(upload.get("accepted").get(0).get("takenOffset").asText()).isEqualTo("+09:00");

        JsonNode drafts = drafts(upload);
        assertThat(ids(drafts)).isEqualTo(ids(upload.get("draftIds"))).hasSize(4);

        JsonNode cafe = drafts.get(0);
        assertThat(names(cafe)).containsExactly("cafe-1", "cafe-2");
        assertThat(cafe.get("localDate").asText()).isEqualTo("2026-05-01");
        assertThat(cafe.get("localTime").asText()).isEqualTo("10:00");
        assertThat(cafe.get("place").get("name").asText()).isEqualTo("사진 촬영 위치");
        assertThat(cafe.get("place").get("latitude").asDouble()).isEqualTo(LAT);
        assertThat(cafe.get("place").get("longitude").asDouble()).isEqualTo(LON);
        assertThat(json(getAs(USER_A, "/api/v1/places"))).isEmpty();
        assertThat(cafe.get("version").asInt()).isZero();
        JsonNode why = cafe.get("grouping");
        assertThat(why.get("kind").asText()).isEqualTo("AUTO");
        assertThat(why.get("reviewReason").isNull()).isTrue();
        assertThat(why.get("gapLimitMinutes").asInt()).isEqualTo(45);
        assertThat(why.get("radiusLimitMeters").asInt()).isEqualTo(120);
        assertThat(why.get("firstTakenAt").asText()).isEqualTo("2026-05-01T10:00:20");
        assertThat(why.get("lastTakenAt").asText()).isEqualTo("2026-05-01T10:20:30");
        assertThat(why.get("longestGapMinutes").asInt()).isEqualTo(21);
        assertThat(why.get("radiusMeters").asInt()).isBetween(11, 13);
        assertThat(why.get("edited").asBoolean()).isFalse();

        // Across midnight: the first photo's date.
        JsonNode bar = drafts.get(1);
        assertThat(names(bar)).containsExactly("bar-1", "bar-2");
        assertThat(bar.get("localDate").asText()).isEqualTo("2026-05-01");

        JsonNode noGps = drafts.get(2);
        assertThat(names(noGps)).containsExactly("no-gps");
        assertThat(noGps.get("grouping").get("kind").asText()).isEqualTo("REVIEW");
        assertThat(noGps.get("grouping").get("reviewReason").asText()).isEqualTo("NO_GPS");
        assertThat(noGps.get("grouping").get("radiusMeters").isNull()).isTrue();
        assertThat(noGps.get("localDate").asText()).isEqualTo("2026-05-01");
        assertThat(noGps.get("localTime").asText()).isEqualTo("10:05");
        assertThat(noGps.get("place").isNull()).isTrue();
        assertThat(noGps.get("photos").get(0).get("hasGps").asBoolean()).isFalse();

        JsonNode noTime = drafts.get(3);
        assertThat(names(noTime)).containsExactly("no-time");
        assertThat(noTime.get("grouping").get("reviewReason").asText()).isEqualTo("NO_TIME");
        assertThat(noTime.get("localDate").isNull()).isTrue();
        assertThat(noTime.get("place").get("latitude").asDouble()).isEqualTo(LAT);
        assertThat(noTime.get("photos").get(0).get("hasGps").asBoolean()).isTrue();
        assertThat(noTime.get("photos").get(0).get("takenAt").isNull()).isTrue();
    }

    @Test
    void gpsIsPrivateAndOnlyExposedAsTheOwnersSelectedPlace() throws Exception {
        JsonNode upload = uploadMixed("auto-private");
        assertThat(upload.toString()).doesNotContain("35.1", "129.1");
        for (JsonNode draft : drafts(upload)) {
            assertThat(draft.get("photos").toString()).doesNotContain("35.1", "129.1");
        }
        assertThat(countRows("SELECT COUNT(*) FROM photo WHERE latitude IS NOT NULL")).isEqualTo(5);
        getAs(USER_B, "/api/v1/uploads/" + upload.get("batchId").asLong() + "/drafts").andExpect(status().isNotFound());
    }

    @Test
    void replayKeepsDraftsTheUserAlreadyEdited() throws Exception {
        JsonNode first = uploadMixed("auto-replay");
        JsonNode cafe = drafts(first).get(0);
        patchJson(USER_A, "/api/v1/drafts/" + cafe.get("id").asLong(),
                draftEdit(0, "2026-04-30", null, null, null, "고침")).andExpect(status().isOk());

        MockMultipartFile[] same = {taken("bar-2", "2026:05:02 00:10:00", LAT + 0.01, LON),
                taken("no-gps", "2026:05:01 10:05:00", null, null),
                taken("cafe-2", "2026:05:01 10:20:30", LAT + 0.0002, LON), taken("no-time", null, LAT, LON),
                taken("cafe-1", "2026:05:01 10:00:20", LAT, LON),
                taken("bar-1", "2026:05:01 23:50:00", LAT + 0.01, LON)};
        JsonNode replay = json(uploadRaw(USER_A, "auto-replay", same).andExpect(status().isOk()));
        assertThat(ids(replay.get("draftIds"))).isEqualTo(ids(first.get("draftIds")));
        assertThat(replay.get("accepted")).isEqualTo(first.get("accepted"));
        assertThat(drafts(first).get(0).get("localDate").asText()).isEqualTo("2026-04-30");
    }

    @Test
    void movingPhotosMarksTheProposalAsEditedAndUpdatesTheFacts() throws Exception {
        JsonNode upload = uploadMixed("auto-move");
        JsonNode drafts = drafts(upload);
        String move = "/api/v1/uploads/" + upload.get("batchId").asLong() + "/drafts/move";
        long cafe = drafts.get(0).get("id").asLong();
        long noTimePhoto = drafts.get(3).get("photos").get(0).get("id").asLong();

        // Moving a photo into the draft it is already in changes nothing about the grouping.
        JsonNode same = json(postJson(USER_A, move, Map.of("photoIds", ids(drafts.get(0).get("photos")),
                "targetDraftId", cafe, "targetVersion", 0)).andExpect(status().isOk()));
        assertThat(same.get(0).get("grouping").get("edited").asBoolean()).isFalse();

        JsonNode moved = json(postJson(USER_A, move, Map.of("photoIds", List.of(noTimePhoto), "targetDraftId", cafe,
                "targetVersion", 1)).andExpect(status().isOk()));
        assertThat(moved.get(0).get("grouping").get("edited").asBoolean()).isTrue();
        assertThat(moved.get(1).get("grouping").get("edited").asBoolean()).isFalse();
        // The NO_TIME draft lost its only photo, so it is gone instead of lingering as an empty card.
        assertThat(moved).hasSize(3);
        assertThat(moved.findValues("id").stream().map(JsonNode::asLong))
                .doesNotContain(drafts.get(3).get("id").asLong());
        // The proposed date is the user's to change; moving photos does not touch it.
        assertThat(moved.get(0).get("localDate").asText()).isEqualTo("2026-05-01");

        JsonNode manual = json(postJson(USER_A, "/api/v1/uploads/" + upload.get("batchId").asLong() + "/drafts",
                Map.of()).andExpect(status().isCreated()));
        assertThat(manual.get("grouping").isNull()).isTrue();
    }

    @Test
    void splittingIntoANewDraftProposesTheEarliestPhotoDateAndTime() throws Exception {
        JsonNode upload = uploadMixed("auto-split");
        long batch = upload.get("batchId").asLong();
        JsonNode cafe = drafts(upload).get(0);
        JsonNode photo = cafe.get("photos").get(0);
        JsonNode created = json(postJson(USER_A, "/api/v1/uploads/" + batch + "/drafts", Map.of())
                .andExpect(status().isCreated()));
        assertThat(created.get("localDate").isNull()).isTrue();

        JsonNode after = json(postJson(USER_A, "/api/v1/uploads/" + batch + "/drafts/move",
                Map.of("photoIds", List.of(photo.get("id").asLong()), "targetDraftId", created.get("id").asLong(),
                        "targetVersion", 0)).andExpect(status().isOk()));
        JsonNode split = StreamSupport.stream(after.spliterator(), false)
                .filter(draft -> draft.get("id").asLong() == created.get("id").asLong()).findFirst().orElseThrow();
        String takenAt = photo.get("takenAt").asText();
        assertThat(split.get("localDate").asText()).isEqualTo(takenAt.substring(0, 10));
        assertThat(split.get("localTime").asText()).isEqualTo(takenAt.substring(11, 16));
    }

    @Test
    void proposedDateIsConfirmedWithoutFurtherInput() throws Exception {
        long bar = drafts(uploadMixed("auto-confirm")).get(1).get("id").asLong();
        JsonNode visit = json(postJson(USER_A, "/api/v1/drafts/" + bar + "/confirm", Map.of("version", 0))
                .andExpect(status().isCreated()));
        assertThat(visit.get("localDate").asText()).isEqualTo("2026-05-01");
        assertThat(visit.get("localTime").asText()).isEqualTo("23:50");
    }

    @Test
    void absurdYearsNeitherFailTheUploadNorTheDraftList() throws Exception {
        JsonNode drafts = drafts(upload(USER_A, "auto-years",
                taken("ok", "2026:05:01 10:00:00", LAT, LON),
                taken("far", "9999:12:31 23:59:59", LAT, LON),
                taken("farther", "+10000:01:01 00:00:00", LAT, LON)));
        assertThat(drafts).hasSize(2);
        assertThat(names(drafts.get(1))).containsExactly("far", "farther");
        assertThat(drafts.get(1).get("grouping").get("reviewReason").asText()).isEqualTo("NO_TIME");
    }

    @Test
    void evidenceUsesTheClockTheUploadWasGroupedBy() throws Exception {
        // 30 minutes apart on the wall clock, 90 minutes apart as instants. The unrelated photo without an offset
        // makes the upload use wall clocks, and the evidence of the other draft has to agree.
        JsonNode drafts = drafts(upload(USER_A, "auto-clock",
                photo("a.jpg", SyntheticPhoto.of("2026:05:01 10:00:00", "+09:00", LAT, LON).jpeg(40, 30, Color.RED)),
                photo("b.jpg", SyntheticPhoto.of("2026:05:01 10:30:00", "+08:00", LAT, LON).jpeg(40, 30, Color.BLUE)),
                photo("c.jpg", SyntheticPhoto.of("2026:05:03 10:00:00", null, LAT, LON).jpeg(40, 30, Color.GREEN))));
        assertThat(names(drafts.get(0))).containsExactly("a.jpg", "b.jpg");
        assertThat(drafts.get(0).get("grouping").get("longestGapMinutes").asInt()).isEqualTo(30);
    }

    @Test
    void pngWithoutExifGoesToReview() throws Exception {
        JsonNode upload = upload(USER_A, "auto-png",
                new MockMultipartFile("photos", "a.png", "image/png", png(50, 40, Color.GREEN)));
        assertThat(drafts(upload).get(0).get("grouping").get("reviewReason").asText()).isEqualTo("NO_TIME");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8})
    void thumbnailIsUprightForEveryOrientation(int orientation) throws Exception {
        byte[] jpeg = SyntheticPhoto.of("2026:05:01 10:00:00", null, LAT, LON).rotated(orientation)
                .jpeg(1000, 600, Color.BLUE);
        JsonNode photo = upload(USER_A, "rot-" + orientation, photo("r.jpg", jpeg)).get("accepted").get(0);
        boolean portrait = orientation >= 5;
        assertThat(photo.get("width").asInt()).isEqualTo(portrait ? 600 : 1000);
        assertThat(photo.get("height").asInt()).isEqualTo(portrait ? 1000 : 600);

        byte[] thumbnail = getAs(USER_A, photo.get("thumbnailUrl").asText()).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(thumbnail, StandardCharsets.ISO_8859_1)).doesNotContain("Exif");
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(thumbnail));
        assertThat(image.getWidth()).isEqualTo(portrait ? 288 : 480);
        assertThat(image.getHeight()).isEqualTo(portrait ? 480 : 288);
        // The red band is along the displayed top edge, blue everywhere else.
        for (int x : new int[] {10, image.getWidth() / 2, image.getWidth() - 10}) {
            assertThat(new Color(image.getRGB(x, 10)).getRed()).isGreaterThan(200);
            assertThat(new Color(image.getRGB(x, image.getHeight() - 10)).getBlue()).isGreaterThan(200);
        }
    }
}
