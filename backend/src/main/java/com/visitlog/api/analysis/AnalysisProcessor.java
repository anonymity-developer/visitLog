package com.visitlog.api.analysis;

import java.io.UncheckedIOException;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.visitlog.api.analysis.AnalysisJobs.Claim;
import com.visitlog.api.common.Db;
import com.visitlog.api.common.Inputs;
import com.visitlog.api.photo.PhotoStorage;

@Service
public class AnalysisProcessor {
    private static final Logger log = LoggerFactory.getLogger(AnalysisProcessor.class);
    private final JdbcClient jdbc;
    private final AnalysisJobs jobs;
    private final PhotoStorage storage;
    private final ExifExtractor exif;
    private final VisitGrouper grouper;
    private final ObjectMapper json;
    private final ImageHintClient images;

    public AnalysisProcessor(JdbcClient jdbc, AnalysisJobs jobs, PhotoStorage storage,
                             ExifExtractor exif, VisitGrouper grouper, ObjectMapper json, ImageHintClient images) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.storage = storage;
        this.exif = exif;
        this.grouper = grouper;
        this.json = json;
        this.images = images;
    }

    private record Source(long id, String storageKey, String mimeType, String thumbnailKey, boolean assigned) {
    }

    private record AnalyzedPhoto(long id, PhotoMetadata metadata) {
    }

    private record ProposedGroup(List<Long> photoIds, String kind, String reason,
                                 String localDate, String localTime, int gapLimitMinutes, int radiusLimitMeters) {
    }

    public void process(Claim claim) throws InterruptedException {
        List<Source> batch = jdbc.sql("""
                SELECT p.id, p.storage_key, p.mime_type, p.thumbnail_key, dp.photo_id IS NOT NULL
                FROM photo p LEFT JOIN draft_photo dp ON dp.photo_id = p.id
                WHERE p.batch_id = :b AND p.user_id = :u
                ORDER BY p.upload_order
                """).param("b", claim.batchId()).param("u", claim.userId())
                .query((rs, row) -> new Source(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getBoolean(5))).list();
        List<Source> pending = batch.stream().filter(source -> !source.assigned()).toList();
        boolean hasPending = !pending.isEmpty();
        List<Source> sources = hasPending ? pending : batch;
        int alreadyProcessed = batch.size() - sources.size();
        List<AnalyzedPhoto> analyzed = new ArrayList<>(sources.size());
        for (Source source : sources) {
            // Delete can race with a reanalysis. A disappeared original contributes no EXIF evidence.
            PhotoMetadata metadata = !source.mimeType().equals("image/png")
                    ? storage.read(source.storageKey()).map(exif::extract).orElse(PhotoMetadata.NONE)
                    : PhotoMetadata.NONE;
            analyzed.add(new AnalyzedPhoto(source.id(), metadata));
            if (!jobs.progress(claim, alreadyProcessed + analyzed.size())) {
                logLostLease(claim);
                return;
            }
        }
        List<VisitGrouper.Group<AnalyzedPhoto>> groups = grouper.group(analyzed, AnalyzedPhoto::metadata);
        Map<Long, ImageHintClient.Hint> hints = Map.of();
        if (images.available() && allowedImageAnalysis(claim)) {
            hints = new HashMap<>();
            Map<Long, Source> byId = new HashMap<>();
            sources.forEach(source -> byId.put(source.id(), source));
            var representatives = new LinkedHashSet<Long>();
            groups.forEach(group -> representatives.add(group.photos().getFirst().id()));
            groups.forEach(group -> representatives.add(group.photos().getLast().id()));
            sources.forEach(source -> representatives.add(source.id()));
            for (long photoId : representatives.stream().limit(4).toList()) {
                if (!jobs.progress(claim, alreadyProcessed + analyzed.size())) {
                    logLostLease(claim);
                    return;
                }
                try {
                    var thumbnail = storage.read(byId.get(photoId).thumbnailKey());
                    if (thumbnail.isPresent()) {
                        var hint = images.extract(thumbnail.get());
                        if (hint.isPresent()) {
                            hints.put(photoId, hint.get());
                        }
                    }
                } catch (UncheckedIOException e) {
                    log.warn("Skipped an unavailable thumbnail during image analysis.");
                }
            }
        }
        var publishedHints = hints;
        if (!jobs.complete(claim, sources.stream().map(Source::id).toList(), hasPending, hasPending ? 0 : groups.size(),
                hasPending ? null : proposal(groups),
                () -> {
                    if (hasPending) {
                        materialize(claim, analyzed, groups);
                    }
                }, () -> saveHints(publishedHints))) {
            logLostLease(claim);
        }
    }

    private boolean allowedImageAnalysis(Claim claim) {
        return jdbc.sql("""
                SELECT image_analysis AND NOT image_hints_paused FROM upload_batch WHERE id = :b AND user_id = :u
                """)
                .param("b", claim.batchId()).param("u", claim.userId()).query(Boolean.class).single();
    }

    private void saveHints(Map<Long, ImageHintClient.Hint> hints) {
        hints.forEach((photo, hint) -> {
            jdbc.sql("DELETE FROM photo_image_hint WHERE photo_id = :p").param("p", photo).update();
            jdbc.sql("INSERT INTO photo_image_hint (photo_id, place_name, category) VALUES (:p, :name, :category)")
                    .param("p", photo).param("name", hint.name(), Types.VARCHAR)
                    .param("category", hint.category()).update();
        });
    }

    private void logLostLease(Claim claim) {
        log.info("Analysis job {} attempt {} lost its lease.", claim.id(), claim.attempt());
    }

    private String proposal(List<VisitGrouper.Group<AnalyzedPhoto>> groups) {
        List<ProposedGroup> suggestions = groups.stream().map(group -> new ProposedGroup(
                group.photos().stream().map(AnalyzedPhoto::id).toList(),
                group.kind().name(), group.reason() == null ? null : group.reason().name(),
                group.localDate() == null ? null : group.localDate().toString(),
                group.localTime() == null ? null : group.localTime().toString(),
                grouper.maxGapMinutes(), grouper.maxRadiusMeters())).toList();
        try {
            return json.writeValueAsString(suggestions);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize analysis proposal", e);
        }
    }

    private void materialize(Claim claim, List<AnalyzedPhoto> analyzed,
                             List<VisitGrouper.Group<AnalyzedPhoto>> groups) {
        for (AnalyzedPhoto photo : analyzed) {
            PhotoMetadata metadata = photo.metadata();
            jdbc.sql("""
                    UPDATE photo SET taken_at = :taken, taken_offset = :offset, latitude = :lat, longitude = :lon
                    WHERE id = :id AND batch_id = :batch AND user_id = :user
                    """).param("taken", metadata.takenAt(), Types.TIMESTAMP)
                    .param("offset", offset(metadata.offset()), Types.VARCHAR)
                    .param("lat", metadata.latitude(), Types.DECIMAL)
                    .param("lon", metadata.longitude(), Types.DECIMAL)
                    .param("id", photo.id()).param("batch", claim.batchId()).param("user", claim.userId())
                    .update();
        }
        LocalDateTime now = Inputs.nowUtc();
        for (VisitGrouper.Group<AnalyzedPhoto> group : groups) {
            Long placeId = capturePlace(claim.userId(), group, now);
            long draftId = Db.insert(jdbc.sql("""
                        INSERT INTO visit_draft (user_id, batch_id, version, status, local_date, local_time, group_kind,
                                                 review_reason, group_gap_minutes, group_radius_meters, place_id,
                                                 created_at, updated_at)
                        VALUES (:u, :b, 0, 'OPEN', :date, :time, :kind, :reason, :gap, :radius, :place, :now, :now)
                        """).param("u", claim.userId()).param("b", claim.batchId())
                    .param("date", group.localDate(), Types.DATE).param("time", captureTime(group), Types.TIME)
                    .param("kind", group.kind().name())
                    .param("reason", group.reason() == null ? null : group.reason().name(), Types.VARCHAR)
                    .param("gap", grouper.maxGapMinutes()).param("radius", grouper.maxRadiusMeters())
                    .param("place", placeId, Types.BIGINT)
                    .param("now", now));
            int order = 0;
            for (AnalyzedPhoto photo : group.photos()) {
                jdbc.sql("INSERT INTO draft_photo (photo_id, draft_id, display_order) VALUES (:p, :d, :o)")
                        .param("p", photo.id()).param("d", draftId).param("o", order++).update();
            }
        }
    }

    private Long capturePlace(long userId, VisitGrouper.Group<AnalyzedPhoto> group, LocalDateTime now) {
        List<Geo.Point> coordinates = group.photos().stream().map(AnalyzedPhoto::metadata)
                .filter(PhotoMetadata::hasGps).map(Geo.Point::of).toList();
        if (coordinates.isEmpty() || coordinates.size() != group.photos().size()
                || Geo.radius(coordinates) > grouper.maxRadiusMeters()) {
            return null;
        }
        Geo.Point first = coordinates.getFirst();
        return Db.insert(jdbc.sql("""
                INSERT INTO place (user_id, name, latitude, longitude, created_at, saved)
                VALUES (:user, '사진 촬영 위치', :latitude, :longitude, :now, FALSE)
                """).param("user", userId).param("latitude", first.latitude()).param("longitude", first.longitude())
                .param("now", now));
    }

    private static LocalTime captureTime(VisitGrouper.Group<AnalyzedPhoto> group) {
        if (group.localTime() != null || group.localDate() == null) {
            return group.localTime();
        }
        List<LocalTime> captureTimes = group.photos().stream().map(photo -> photo.metadata().takenAt())
                .map(time -> time.toLocalTime().truncatedTo(ChronoUnit.MINUTES)).distinct().toList();
        return captureTimes.size() == 1 ? captureTimes.getFirst() : null;
    }

    private static String offset(ZoneOffset offset) {
        return offset == null ? null : ZoneOffset.UTC.equals(offset) ? "+00:00" : offset.getId();
    }
}
