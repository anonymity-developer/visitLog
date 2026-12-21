package com.visitlog.api.analysis;

import java.sql.Types;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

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

    public AnalysisProcessor(JdbcClient jdbc, AnalysisJobs jobs, PhotoStorage storage,
                             ExifExtractor exif, VisitGrouper grouper, ObjectMapper json) {
        this.jdbc = jdbc;
        this.jobs = jobs;
        this.storage = storage;
        this.exif = exif;
        this.grouper = grouper;
        this.json = json;
    }

    private record Source(long id, String storageKey, String mimeType) {
    }

    private record AnalyzedPhoto(long id, PhotoMetadata metadata) {
    }

    private record ProposedGroup(List<Long> photoIds, String kind, String reason,
                                 String localDate, String localTime, int gapLimitMinutes, int radiusLimitMeters) {
    }

    public void process(Claim claim) {
        List<Source> sources = jdbc.sql("""
                SELECT id, storage_key, mime_type FROM photo WHERE batch_id = :b AND user_id = :u
                ORDER BY upload_order
                """).param("b", claim.batchId()).param("u", claim.userId())
                .query((rs, row) -> new Source(rs.getLong(1), rs.getString(2), rs.getString(3))).list();
        List<AnalyzedPhoto> analyzed = new ArrayList<>(sources.size());
        for (Source source : sources) {
            // Delete can race with a reanalysis. A disappeared original contributes no EXIF evidence.
            PhotoMetadata metadata = source.mimeType().equals("image/jpeg")
                    ? storage.read(source.storageKey()).map(exif::extract).orElse(PhotoMetadata.NONE)
                    : PhotoMetadata.NONE;
            analyzed.add(new AnalyzedPhoto(source.id(), metadata));
            if (!jobs.progress(claim, analyzed.size())) {
                logLostLease(claim);
                return;
            }
        }
        List<VisitGrouper.Group<AnalyzedPhoto>> groups = grouper.group(analyzed, AnalyzedPhoto::metadata);
        if (!jobs.complete(claim, sources.stream().map(Source::id).toList(), groups.size(), proposal(groups),
                () -> materialize(claim, analyzed, groups))) {
            logLostLease(claim);
        }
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
            long draftId = Db.insert(jdbc.sql("""
                        INSERT INTO visit_draft (user_id, batch_id, version, status, local_date, local_time, group_kind,
                                                 review_reason, group_gap_minutes, group_radius_meters,
                                                 created_at, updated_at)
                        VALUES (:u, :b, 0, 'OPEN', :date, :time, :kind, :reason, :gap, :radius, :now, :now)
                        """).param("u", claim.userId()).param("b", claim.batchId())
                    .param("date", group.localDate(), Types.DATE).param("time", group.localTime(), Types.TIME)
                    .param("kind", group.kind().name())
                    .param("reason", group.reason() == null ? null : group.reason().name(), Types.VARCHAR)
                    .param("gap", grouper.maxGapMinutes()).param("radius", grouper.maxRadiusMeters())
                    .param("now", now));
            int order = 0;
            for (AnalyzedPhoto photo : group.photos()) {
                jdbc.sql("INSERT INTO draft_photo (photo_id, draft_id, display_order) VALUES (:p, :d, :o)")
                        .param("p", photo.id()).param("d", draftId).param("o", order++).update();
            }
        }
    }

    private static String offset(ZoneOffset offset) {
        return offset == null ? null : ZoneOffset.UTC.equals(offset) ? "+00:00" : offset.getId();
    }
}
