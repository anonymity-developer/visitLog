package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.zip.CRC32;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import com.fasterxml.jackson.databind.JsonNode;
import com.visitlog.api.photo.PhotoStorage;

/** Scenario 2 (per-file rejection), scenario 6 (idempotency key), pixel limit, EXIF removal, path safety. */
class UploadValidationTest extends ApiTestSupport {

    @Autowired
    PhotoStorage storage;

    @Test
    void rejectsInvalidFilesIndividuallyAndAcceptsTheRest() throws Exception {
        byte[] validJpeg = jpeg(800, 600, Color.ORANGE);
        byte[] headerOnlyJpeg = Arrays.copyOf(validJpeg, 20);
        JsonNode body = upload(USER_A, "mixed-1",
                photo("ok.jpg", validJpeg),
                new MockMultipartFile("photos", "memo.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)),
                photo("renamed.jpg", "this is plain text".getBytes(StandardCharsets.UTF_8)),
                photo("broken.jpg", headerOnlyJpeg),
                new MockMultipartFile("photos", "ok.png", "image/png", png(300, 500, Color.GREEN)),
                photo("empty.jpg", new byte[0]));

        assertThat(body.get("accepted")).hasSize(2);
        assertThat(body.get("accepted").get(0).get("fileName").asText()).isEqualTo("ok.jpg");
        assertThat(body.get("accepted").get(0).get("width").asInt()).isEqualTo(800);
        assertThat(body.get("accepted").get(1).get("fileName").asText()).isEqualTo("ok.png");
        assertThat(body.get("accepted").get(1).get("height").asInt()).isEqualTo(500);

        JsonNode rejected = body.get("rejected");
        assertThat(rejected).hasSize(4);
        assertRejected(rejected.get(0), 1, "memo.txt", "UNSUPPORTED_TYPE");
        assertRejected(rejected.get(1), 2, "renamed.jpg", "UNSUPPORTED_TYPE");
        assertRejected(rejected.get(2), 3, "broken.jpg", "DECODE_FAILED");
        assertRejected(rejected.get(3), 5, "empty.jpg", "EMPTY_FILE");

        assertThat(body.get("draftIds")).hasSize(1);
        assertThat(countRows("SELECT COUNT(*) FROM photo")).isEqualTo(2);
        assertThat(countRows("SELECT COUNT(*) FROM draft_photo")).isEqualTo(2);
        assertThat(jdbc.sql("SELECT mime_type FROM photo ORDER BY upload_order").query(String.class).list())
                .containsExactly("image/jpeg", "image/png");
    }

    /** Synthetic 64x48 WebP with EXIF orientation 6 (90 degrees clockwise) and DateTimeOriginal 2026:05:04 13:20:00. */
    private static final byte[] WEBP_WITH_EXIF = Base64.getDecoder().decode(
            "UklGRrAAAABXRUJQVlA4WAoAAAAIAAAAPwAALwAAVlA4ID4AAACQAwCdASpAADAAPrVaqE+nJSOiIqgA4BaJZwB2AAAqNMY4fBmAAP7L"
                    + "t///BBXMy9nh//+Fa3s9geY+QQAAAEVYSUZMAAAATU0AKgAAAAgAAgESAAMAAAABAAYAAIdpAAQAAAABAAAAJgAAAAAAAZADAAIA"
                    + "AAAUAAAAOAAAAAAyMDI2OjA1OjA0IDEzOjIwOjAwAA==");

    @Test
    void acceptsWebpAndReadsItsExif() throws Exception {
        JsonNode body = upload(USER_A, "webp-1",
                new MockMultipartFile("photos", "phone.webp", "image/webp", WEBP_WITH_EXIF),
                new MockMultipartFile("photos", "cut.webp", "image/webp", Arrays.copyOf(WEBP_WITH_EXIF, 40)));

        assertThat(body.get("accepted")).hasSize(1);
        JsonNode photo = body.get("accepted").get(0);
        // Orientation 6 swaps the displayed width and height.
        assertThat(photo.get("width").asInt()).isEqualTo(48);
        assertThat(photo.get("height").asInt()).isEqualTo(64);
        assertThat(photo.get("takenAt").asText()).isEqualTo("2026-05-04T13:20:00");
        assertRejected(body.get("rejected").get(0), 1, "cut.webp", "DECODE_FAILED");
        assertThat(jdbc.sql("SELECT mime_type FROM photo").query(String.class).single()).isEqualTo("image/webp");
        getAs(USER_A, "/api/v1/photos/" + photo.get("id").asLong() + "/thumbnail").andExpect(status().isOk());
    }

    @Test
    void allInvalidFilesCreateNoBatchAndReturn400() throws Exception {
        uploadRaw(USER_A, "bad-1",
                photo("a.jpg", "nope".getBytes(StandardCharsets.UTF_8)),
                photo("b.jpg", Arrays.copyOf(jpeg(100, 100, Color.RED), 20)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"))
                .andExpect(jsonPath("$.details.length()").value(2))
                .andExpect(jsonPath("$.details[0].code").value("UNSUPPORTED_TYPE"))
                .andExpect(jsonPath("$.details[1].code").value("DECODE_FAILED"));
        assertThat(countRows("SELECT COUNT(*) FROM upload_batch")).isZero();
        assertThat(countRows("SELECT COUNT(*) FROM photo")).isZero();
    }

    @Test
    void enforcesFileCountAndIdempotencyKeyPresence() throws Exception {
        uploadRaw(USER_A, "too-many", jpegs("many-", 11))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        uploadRaw(USER_A, null, jpegs("nokey-", 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION"));
        uploadRaw(USER_A, "x".repeat(101), jpegs("longkey-", 1))
                .andExpect(status().isBadRequest());
        uploadRaw(USER_A, "no-files")
                .andExpect(status().isBadRequest());
        assertThat(countRows("SELECT COUNT(*) FROM upload_batch")).isZero();
    }

    @Test
    void sameKeySameFilesReplaysAndDifferentFilesConflict() throws Exception {
        MockMultipartFile[] files = jpegs("idem-", 2);
        JsonNode first = upload(USER_A, "idem-key", files);

        JsonNode replay = json(uploadRaw(USER_A, "idem-key", files).andExpect(status().isOk()));
        assertThat(replay.get("batchId").asLong()).isEqualTo(first.get("batchId").asLong());
        assertThat(ids(replay.get("accepted"))).isEqualTo(ids(first.get("accepted")));
        assertThat(ids(replay.get("draftIds"))).isEqualTo(ids(first.get("draftIds")));
        assertThat(countRows("SELECT COUNT(*) FROM upload_batch")).isEqualTo(1);
        assertThat(countRows("SELECT COUNT(*) FROM photo")).isEqualTo(2);

        uploadRaw(USER_A, "idem-key", jpegs("other-", 3))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        assertThat(countRows("SELECT COUNT(*) FROM upload_batch")).isEqualTo(1);

        // Keys are scoped per user.
        JsonNode otherUser = upload(USER_B, "idem-key", files);
        assertThat(otherUser.get("batchId").asLong()).isNotEqualTo(first.get("batchId").asLong());
    }

    @Test
    void rejectsImagesWhoseHeaderExceedsThePixelLimitBeforeDecoding() throws Exception {
        // A tiny real PNG whose IHDR claims 20000x20000 (400 MP > 40 MP) with a valid CRC.
        byte[] forged = forgePngSize(png(10, 10, Color.BLUE), 20_000, 20_000);
        JsonNode body = upload(USER_A, "bomb-1",
                photo("ok.jpg", jpeg(64, 64, Color.GRAY)),
                new MockMultipartFile("photos", "huge.png", "image/png", forged));
        assertThat(body.get("accepted")).hasSize(1);
        assertRejected(body.get("rejected").get(0), 1, "huge.png", "DECODE_FAILED");
    }

    @Test
    void thumbnailIsReencodedWithoutExif() throws Exception {
        byte[] withExif = insertExifSegment(jpeg(800, 600, Color.CYAN));
        assertThat(contains(withExif, "Exif")).isTrue();
        JsonNode body = upload(USER_A, "exif-1", photo("exif.jpg", withExif));
        long photoId = body.get("accepted").get(0).get("id").asLong();
        assertThat(body.get("accepted").get(0).get("width").asInt()).isEqualTo(800);

        byte[] thumbnail = getAs(USER_A, "/api/v1/photos/" + photoId + "/thumbnail")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(thumbnail).isNotEmpty();
        assertThat(contains(thumbnail, "Exif")).isFalse();
    }

    @Test
    void pathInOriginalFileNameDoesNotEscapeUserDirectory() throws Exception {
        JsonNode body = upload(USER_A, "path-1", photo("../x.jpg", jpeg(64, 48, Color.PINK)),
                photo("..\\..\\y.jpg", jpeg(64, 48, Color.PINK)));
        assertThat(body.get("accepted").get(0).get("fileName").asText()).isEqualTo("x.jpg");
        assertThat(body.get("accepted").get(1).get("fileName").asText()).isEqualTo("y.jpg");

        Path userDir = storage.root().resolve(String.valueOf(USER_A));
        for (String key : jdbc.sql("SELECT storage_key FROM photo UNION ALL SELECT thumbnail_key FROM photo")
                .query(String.class).list()) {
            Path path = storage.pathOf(key);
            assertThat(path.normalize()).startsWithRaw(userDir);
            assertThat(path.getParent()).isEqualTo(userDir);
            assertThat(Files.isRegularFile(path)).isTrue();
            assertThat(key).doesNotContain("..").doesNotContain("x.jpg").doesNotContain("y.jpg");
        }
        assertThat(Files.exists(storage.root().resolve("x.jpg"))).isFalse();
        assertThat(Files.exists(storage.root().getParent().resolve("x.jpg"))).isFalse();
    }

    /** Overwrites IHDR width/height and recomputes the chunk CRC (type + data = bytes 12..28). */
    private static byte[] forgePngSize(byte[] png, int width, int height) {
        byte[] copy = png.clone();
        ByteBuffer buffer = ByteBuffer.wrap(copy);
        assertThat(new String(copy, 12, 4, StandardCharsets.ISO_8859_1)).isEqualTo("IHDR");
        buffer.putInt(16, width);
        buffer.putInt(20, height);
        CRC32 crc = new CRC32();
        crc.update(copy, 12, 17);
        buffer.putInt(29, (int) crc.getValue());
        return copy;
    }

    /** Inserts a synthetic APP1 "Exif\0\0" segment (empty big-endian TIFF IFD) right after the JFIF APP0. */
    private static byte[] insertExifSegment(byte[] jpeg) {
        assertThat(jpeg[2] & 0xFF).isEqualTo(0xFF);
        assertThat(jpeg[3] & 0xFF).isEqualTo(0xE0);
        int insertAt = 4 + (((jpeg[4] & 0xFF) << 8) | (jpeg[5] & 0xFF));
        byte[] payload = {'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0};
        int length = payload.length + 2;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, insertAt);
        out.write(0xFF);
        out.write(0xE1);
        out.write(length >> 8);
        out.write(length & 0xFF);
        out.writeBytes(payload);
        out.write(jpeg, insertAt, jpeg.length - insertAt);
        return out.toByteArray();
    }

    private static boolean contains(byte[] data, String ascii) {
        return new String(data, StandardCharsets.ISO_8859_1).contains(ascii);
    }

    private static void assertRejected(JsonNode node, int index, String fileName, String code) {
        assertThat(node.get("index").asInt()).isEqualTo(index);
        assertThat(node.get("fileName").asText()).isEqualTo(fileName);
        assertThat(node.get("code").asText()).isEqualTo(code);
        assertThat(node.get("message").asText()).isNotBlank();
    }
}
