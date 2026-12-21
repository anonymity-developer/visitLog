package com.visitlog.api.analysis;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Splits one upload into visit drafts by capture time and position. Photos without a time or position are never
 * assigned to a visit; they go to separate REVIEW drafts. The rules are in docs/data-api.md.
 */
@Component
public class VisitGrouper {

    public enum Kind { AUTO, REVIEW, MANUAL }

    public enum ReviewReason { NO_GPS, NO_TIME }

    /** Photos of one proposed draft in display order, with the proposed local date and time (null when unknown). */
    public record Group<T>(Kind kind, ReviewReason reason, LocalDate localDate, LocalTime localTime, List<T> photos) {
    }

    /** Facts about a draft's current photos. Gap and radius are only set for AUTO drafts. */
    public record Evidence(LocalDateTime firstTakenAt, LocalDateTime lastTakenAt, Integer longestGapMinutes,
                           Integer radiusMeters) {
    }

    private final Duration maxGap;
    private final int maxRadiusMeters;

    public VisitGrouper(@Value("${visitlog.grouping.max-gap}") Duration maxGap,
                        @Value("${visitlog.grouping.max-radius-meters}") int maxRadiusMeters) {
        if (maxGap.toMinutes() < 1 || !maxGap.equals(Duration.ofMinutes(maxGap.toMinutes()))) {
            throw new IllegalArgumentException("visitlog.grouping.max-gap must be a positive number of whole minutes");
        }
        if (maxRadiusMeters < 1) {
            throw new IllegalArgumentException("visitlog.grouping.max-radius-meters must be positive");
        }
        this.maxGap = maxGap;
        this.maxRadiusMeters = maxRadiusMeters;
    }

    public int maxGapMinutes() {
        return Math.toIntExact(maxGap.toMinutes());
    }

    public int maxRadiusMeters() {
        return maxRadiusMeters;
    }

    /** AUTO groups in capture order, then NO_GPS drafts by date, then one NO_TIME draft. Every photo is in one group. */
    public <T> List<Group<T>> group(List<T> photos, Function<T, PhotoMetadata> metadata) {
        List<T> noTime = photos.stream().filter(p -> metadata.apply(p).takenAt() == null).toList();
        Function<T, LocalDateTime> clock = clock(comparesInstants(photos.stream().map(metadata).toList()), metadata);
        List<T> timed = photos.stream().filter(p -> metadata.apply(p).takenAt() != null)
                .sorted(Comparator.comparing(clock)).toList();

        List<Group<T>> result = new ArrayList<>();
        Map<LocalDate, List<T>> noGpsByDate = new TreeMap<>();
        List<T> current = new ArrayList<>();
        List<Geo.Point> points = new ArrayList<>();
        for (T photo : timed) {
            PhotoMetadata facts = metadata.apply(photo);
            if (!facts.hasGps()) {
                noGpsByDate.computeIfAbsent(facts.takenAt().toLocalDate(), date -> new ArrayList<>()).add(photo);
                continue;
            }
            Geo.Point point = Geo.Point.of(facts);
            if (!current.isEmpty()
                    && !joins(clock.apply(current.get(current.size() - 1)), clock.apply(photo), points, point)) {
                result.add(auto(current, metadata));
                current = new ArrayList<>();
                points = new ArrayList<>();
            }
            current.add(photo);
            points.add(point);
        }
        if (!current.isEmpty()) {
            result.add(auto(current, metadata));
        }
        // Same date is not evidence of the same visit, so only the date (an EXIF fact) is proposed.
        noGpsByDate.forEach((date, group) ->
                result.add(new Group<>(Kind.REVIEW, ReviewReason.NO_GPS, date, null, group)));
        if (!noTime.isEmpty()) {
            result.add(new Group<>(Kind.REVIEW, ReviewReason.NO_TIME, null, null, noTime));
        }
        return result;
    }

    /** Real instants only when every timed photo of the upload has an offset; one unknown offset makes them incomparable. */
    public static boolean comparesInstants(List<PhotoMetadata> upload) {
        return upload.stream().allMatch(photo -> photo.takenAt() == null || photo.offset() != null);
    }

    /** @param instants {@link #comparesInstants} of the whole upload, so the facts use the clock the photos were grouped by */
    public Evidence evidence(Kind kind, List<PhotoMetadata> photos, boolean instants) {
        Function<PhotoMetadata, LocalDateTime> clock = clock(instants, Function.identity());
        List<PhotoMetadata> timed = photos.stream().filter(p -> p.takenAt() != null)
                .sorted(Comparator.comparing(clock)).toList();
        LocalDateTime first = timed.isEmpty() ? null : timed.get(0).takenAt();
        LocalDateTime last = timed.isEmpty() ? null : timed.get(timed.size() - 1).takenAt();
        if (kind != Kind.AUTO) {
            return new Evidence(first, last, null, null);
        }
        Integer longestGap = null;
        if (!timed.isEmpty()) {
            Duration longest = Duration.ZERO;
            for (int i = 1; i < timed.size(); i++) {
                Duration gap = Duration.between(clock.apply(timed.get(i - 1)), clock.apply(timed.get(i)));
                longest = gap.compareTo(longest) > 0 ? gap : longest;
            }
            // Rounded up so that a shown gap never understates the real one.
            longestGap = Math.toIntExact((longest.toSeconds() + 59) / 60);
        }
        List<Geo.Point> points = photos.stream().filter(PhotoMetadata::hasGps).map(Geo.Point::of).toList();
        Integer radius = points.isEmpty() ? null : (int) Math.ceil(Geo.radius(points));
        return new Evidence(first, last, longestGap, radius);
    }

    private boolean joins(LocalDateTime previousTime, LocalDateTime time, List<Geo.Point> points, Geo.Point point) {
        if (Duration.between(previousTime, time).compareTo(maxGap) > 0
                || Geo.meters(points.get(points.size() - 1), point) > maxRadiusMeters) {
            return false;
        }
        List<Geo.Point> extended = new ArrayList<>(points);
        extended.add(point);
        return Geo.radius(extended) <= maxRadiusMeters;
    }

    private static <T> Group<T> auto(List<T> photos, Function<T, PhotoMetadata> metadata) {
        LocalDateTime first = metadata.apply(photos.get(0)).takenAt();
        // Drafts edit whole minutes; keeping seconds here would make an untouched form differ from the server value.
        LocalTime time = LocalTime.of(first.getHour(), first.getMinute());
        return new Group<>(Kind.AUTO, null, first.toLocalDate(), time, photos);
    }

    private static <T> Function<T, LocalDateTime> clock(boolean instants, Function<T, PhotoMetadata> metadata) {
        return photo -> {
            PhotoMetadata facts = metadata.apply(photo);
            return instants
                    ? facts.takenAt().atOffset(facts.offset()).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime()
                    : facts.takenAt();
        };
    }
}
