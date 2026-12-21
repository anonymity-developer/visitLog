package com.visitlog.api.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.visitlog.api.analysis.VisitGrouper.Group;
import com.visitlog.api.analysis.VisitGrouper.Kind;
import com.visitlog.api.analysis.VisitGrouper.ReviewReason;

class VisitGrouperTest {

    private static final double LAT = 37.5;
    private static final double LON = 127.0;
    private static final double METERS_PER_DEGREE = 111_195.08;

    private final VisitGrouper grouper = new VisitGrouper(Duration.ofMinutes(45), 120);

    private static PhotoMetadata at(String time, double metersNorth) {
        return new PhotoMetadata(LocalDateTime.parse(time), null, LAT + metersNorth / METERS_PER_DEGREE, LON, 1);
    }

    private static PhotoMetadata noGps(String time) {
        return new PhotoMetadata(LocalDateTime.parse(time), null, null, null, 1);
    }

    private static PhotoMetadata withOffset(String time, int hours) {
        return new PhotoMetadata(LocalDateTime.parse(time), ZoneOffset.ofHours(hours), LAT, LON, 1);
    }

    private List<Group<PhotoMetadata>> group(PhotoMetadata... photos) {
        return grouper.group(List.of(photos), Function.identity());
    }

    private List<Integer> sizes(PhotoMetadata... photos) {
        return group(photos).stream().map(g -> g.photos().size()).toList();
    }

    @Test
    void gapLimitIsInclusive() {
        assertThat(sizes(at("2026-05-01T10:00:00", 0), at("2026-05-01T10:45:00", 0))).containsExactly(2);
        assertThat(sizes(at("2026-05-01T10:00:00", 0), at("2026-05-01T10:45:01", 0))).containsExactly(1, 1);
    }

    @Test
    void distanceLimitAppliesToThePreviousPhoto() {
        assertThat(sizes(at("2026-05-01T10:00:00", 0), at("2026-05-01T10:01:00", 119))).containsExactly(2);
        assertThat(sizes(at("2026-05-01T10:00:00", 0), at("2026-05-01T10:01:00", 121))).containsExactly(1, 1);
    }

    @Test
    void walkingInSmallStepsStillEndsAtTheGroupRadius() {
        // Each step is 75 m, but a fifth photo would stretch the group to a 150 m radius around its center.
        PhotoMetadata[] walk = {at("2026-05-01T10:00:00", 0), at("2026-05-01T10:05:00", 75),
                at("2026-05-01T10:10:00", 150), at("2026-05-01T10:15:00", 225), at("2026-05-01T10:20:00", 300)};
        assertThat(sizes(walk)).containsExactly(4, 1);
    }

    @Test
    void revisitOfTheSamePlaceIsASeparateGroup() {
        assertThat(sizes(at("2026-05-01T10:00:00", 0), at("2026-05-01T12:00:00", 900), at("2026-05-01T14:00:00", 0)))
                .containsExactly(1, 1, 1);
    }

    @Test
    void groupAcrossMidnightProposesTheFirstPhotosDate() {
        Group<PhotoMetadata> group = group(at("2026-05-02T00:10:00", 0), at("2026-05-01T23:50:30", 0)).get(0);
        assertThat(group.photos()).hasSize(2);
        assertThat(group.localDate()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(group.localTime()).isEqualTo(LocalTime.of(23, 50));
    }

    @Test
    void photosWithoutGpsOrTimeAreNeverGroupedIntoAVisit() {
        PhotoMetadata undatedAtSamePlace = new PhotoMetadata(null, null, LAT, LON, 1);
        var groups = group(at("2026-05-01T10:00:00", 0), noGps("2026-05-01T10:01:00"), undatedAtSamePlace,
                PhotoMetadata.NONE, noGps("2026-05-02T09:00:00"), noGps("2026-05-01T20:00:00"));
        assertThat(groups).extracting(Group::kind)
                .containsExactly(Kind.AUTO, Kind.REVIEW, Kind.REVIEW, Kind.REVIEW);
        assertThat(groups).extracting(Group::reason)
                .containsExactly(null, ReviewReason.NO_GPS, ReviewReason.NO_GPS, ReviewReason.NO_TIME);
        assertThat(groups).extracting(Group::localDate)
                .containsExactly(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 2), null);
        assertThat(groups).extracting(g -> g.photos().size()).containsExactly(1, 2, 1, 2);
        assertThat(groups.subList(1, 4)).allSatisfy(g -> assertThat(g.localTime()).isNull());
    }

    @Test
    void photosWithoutGpsDoNotBridgeALongGap() {
        assertThat(sizes(at("2026-05-01T10:00:00", 0), noGps("2026-05-01T10:30:00"), at("2026-05-01T11:00:00", 0)))
                .containsExactly(1, 1, 1);
    }

    @Test
    void offsetsAreUsedOnlyWhenEveryPhotoHasOne() {
        // 10:00+09:00 and 09:10+08:00 are ten minutes apart.
        var groups = group(withOffset("2026-05-01T09:10:00", 8), withOffset("2026-05-01T10:00:00", 9));
        assertThat(groups).hasSize(1);
        assertThat(groups.get(0).localTime()).isEqualTo(LocalTime.of(10, 0));
        // With one unknown offset the wall clocks are compared: 50 minutes apart.
        assertThat(sizes(withOffset("2026-05-01T09:10:00", 8), at("2026-05-01T10:00:00", 0))).containsExactly(1, 1);
    }

    @Test
    void evidenceDescribesTheGroup() {
        var evidence = grouper.evidence(Kind.AUTO, List.of(at("2026-05-01T10:00:00", 0), at("2026-05-01T10:30:01", 100),
                at("2026-05-01T10:40:00", 0)), false);
        assertThat(evidence.firstTakenAt()).isEqualTo("2026-05-01T10:00:00");
        assertThat(evidence.lastTakenAt()).isEqualTo("2026-05-01T10:40:00");
        assertThat(evidence.longestGapMinutes()).isEqualTo(31);
        assertThat(evidence.radiusMeters()).isEqualTo(67);
        assertThat(grouper.evidence(Kind.REVIEW, List.of(noGps("2026-05-01T10:00:00")), false).longestGapMinutes()).isNull();
        assertThat(grouper.evidence(Kind.AUTO, List.of(), true).radiusMeters()).isNull();
    }

    @Test
    void radiusWorksAcrossThe180thMeridian() {
        PhotoMetadata west = new PhotoMetadata(LocalDateTime.parse("2026-05-01T10:00:00"), null, 0.1, 179.9999, 1);
        PhotoMetadata east = new PhotoMetadata(LocalDateTime.parse("2026-05-01T10:01:00"), null, 0.1, -179.9999, 1);
        assertThat(sizes(west, east)).containsExactly(2);
    }

    @Test
    void invalidLimitsFailAtStartup() {
        assertThatThrownBy(() -> new VisitGrouper(Duration.ZERO, 120)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VisitGrouper(Duration.ofSeconds(90), 120)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VisitGrouper(Duration.ofMinutes(45), 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
