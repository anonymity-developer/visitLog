package com.visitlog.api.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.awt.Color;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ExifExtractorTest {

    private final ExifExtractor extractor = new ExifExtractor();

    private PhotoMetadata extract(SyntheticPhoto photo) {
        return extractor.extract(photo.jpeg(40, 30, Color.GRAY));
    }

    @Test
    void readsLocalTimeOffsetPositionAndOrientation() {
        PhotoMetadata photo = extract(SyntheticPhoto.of("2026:05:01 23:50:07", "+09:00", 37.566512, 126.978034).rotated(6));
        assertThat(photo.takenAt()).isEqualTo(LocalDateTime.of(2026, 5, 1, 23, 50, 7));
        assertThat(photo.offset()).isEqualTo(ZoneOffset.ofHours(9));
        assertThat(photo.latitude()).isCloseTo(37.566512, within(0.000002));
        assertThat(photo.longitude()).isCloseTo(126.978034, within(0.000002));
        assertThat(photo.orientation()).isEqualTo(6);
    }

    @Test
    void readsSouthernAndWesternHemispheres() {
        PhotoMetadata photo = extract(SyntheticPhoto.of(null, null, -33.4489, -70.6693));
        assertThat(photo.latitude()).isCloseTo(-33.4489, within(0.000002));
        assertThat(photo.longitude()).isCloseTo(-70.6693, within(0.000002));
    }

    @Test
    void missingValuesStayMissing() {
        assertThat(extract(SyntheticPhoto.of("2026:05:01 10:00:00", null, null, null)).offset()).isNull();
        assertThat(extract(SyntheticPhoto.of("2026:05:01 10:00:00", null, null, null)).hasGps()).isFalse();
        assertThat(extract(SyntheticPhoto.of(null, "+09:00", 37.5, 127.0)).takenAt()).isNull();
        // The edit date is not a capture date.
        assertThat(extract(new SyntheticPhoto(null, null, null, null, 1, "2026:05:01 10:00:00")).takenAt()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0000:00:00 00:00:00", "    :  :     :  :  ", "2026:02:30 10:00:00", "2026-05-01 10:00:00",
            "0001:01:01 00:00:00", "9999:12:31 23:59:59", "+10000:01:01 00:00:00", "garbage"})
    void unusableTimesAreMissing(String raw) {
        assertThat(extract(SyntheticPhoto.of(raw, "+09:00", null, null)).takenAt()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"+99:00", "9", "Asia/Seoul"})
    void unusableOffsetsAreMissingButTheTimeIsKept(String raw) {
        PhotoMetadata photo = extract(SyntheticPhoto.of("2026:05:01 10:00:00", raw, null, null));
        assertThat(photo.offset()).isNull();
        assertThat(photo.takenAt()).isNotNull();
    }

    @Test
    void unusablePositionsAreMissing() {
        assertThat(extract(SyntheticPhoto.of(null, null, 0.0, 0.0)).hasGps()).isFalse();
        assertThat(extract(SyntheticPhoto.of(null, null, 95.0, 127.0)).hasGps()).isFalse();
        assertThat(extract(SyntheticPhoto.of(null, null, 37.0, 200.0)).hasGps()).isFalse();
    }

    @Test
    void unknownOrientationMeansUpright() {
        assertThat(extract(SyntheticPhoto.of(null, null, null, null).rotated(0)).orientation()).isEqualTo(1);
        assertThat(extract(SyntheticPhoto.of(null, null, null, null).rotated(9)).orientation()).isEqualTo(1);
    }

    @Test
    void damagedExifNeverThrows() {
        byte[] jpeg = SyntheticPhoto.of("2026:05:01 10:00:00", "+09:00", 37.5, 127.0).jpeg(40, 30, Color.GRAY);
        Random random = new Random(7);
        for (int i = 0; i < 3000; i++) {
            byte[] damaged = jpeg.clone();
            for (int j = 0; j < 4; j++) {
                damaged[20 + random.nextInt(260)] = (byte) random.nextInt(256);
            }
            assertThat(extractor.extract(damaged)).isNotNull();
        }
        assertThat(extractor.extract(new byte[] {(byte) 0xFF, (byte) 0xD8})).isEqualTo(PhotoMetadata.NONE);
    }
}
