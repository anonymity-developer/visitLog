package com.visitlog.api.photo;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.visitlog.api.analysis.PhotoMetadata;

/** Photo reads scoped to the owning user. */
@Component
public class PhotoQueries {

    private final JdbcClient jdbc;

    public PhotoQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private record Owned(long ownerId, PhotoDto photo) {
    }

    private record OwnedMetadata(long ownerId, PhotoMetadata metadata) {
    }

    private static PhotoDto toDto(ResultSet rs) throws SQLException {
        return PhotoDto.of(rs.getLong("id"), rs.getString("original_name"), rs.getInt("width"), rs.getInt("height"),
                rs.getObject("taken_at", LocalDateTime.class), rs.getString("taken_offset"),
                rs.getBigDecimal("latitude") != null);
    }

    public List<PhotoDto> byBatch(long userId, long batchId) {
        return jdbc.sql("""
                        SELECT id, original_name, width, height, taken_at, taken_offset, latitude FROM photo
                        WHERE user_id = :u AND batch_id = :b
                        ORDER BY upload_order, id
                        """)
                .param("u", userId)
                .param("b", batchId)
                .query((rs, n) -> toDto(rs))
                .list();
    }

    /** Photos per draft id in display order. Every requested id has an entry (possibly empty). */
    public Map<Long, List<PhotoDto>> byDraftIds(long userId, Collection<Long> draftIds) {
        Map<Long, List<PhotoDto>> result = new LinkedHashMap<>();
        draftIds.forEach(id -> result.put(id, new ArrayList<>()));
        if (draftIds.isEmpty()) {
            return result;
        }
        List<Owned> rows = jdbc.sql("""
                        SELECT dp.draft_id, p.id, p.original_name, p.width, p.height,
                               p.taken_at, p.taken_offset, p.latitude
                        FROM draft_photo dp JOIN photo p ON p.id = dp.photo_id
                        WHERE dp.draft_id IN (:ids) AND p.user_id = :u
                        ORDER BY dp.draft_id, dp.display_order, p.id
                        """)
                .param("ids", draftIds)
                .param("u", userId)
                .query((rs, n) -> new Owned(rs.getLong("draft_id"), toDto(rs)))
                .list();
        rows.forEach(row -> result.computeIfAbsent(row.ownerId(), k -> new ArrayList<>()).add(row.photo()));
        return result;
    }

    /** Capture metadata per draft id, including coordinates: for calculations only, never returned to clients. */
    public Map<Long, List<PhotoMetadata>> metadataByDraftIds(long userId, Collection<Long> draftIds) {
        Map<Long, List<PhotoMetadata>> result = new LinkedHashMap<>();
        if (draftIds.isEmpty()) {
            return result;
        }
        List<OwnedMetadata> rows = jdbc.sql("""
                        SELECT dp.draft_id, p.taken_at, p.taken_offset, p.latitude, p.longitude
                        FROM draft_photo dp JOIN photo p ON p.id = dp.photo_id
                        WHERE dp.draft_id IN (:ids) AND p.user_id = :u
                        ORDER BY dp.draft_id, dp.display_order, p.id
                        """)
                .param("ids", draftIds)
                .param("u", userId)
                .query((rs, n) -> {
                    String offset = rs.getString("taken_offset");
                    boolean gps = rs.getBigDecimal("latitude") != null;
                    return new OwnedMetadata(rs.getLong("draft_id"), new PhotoMetadata(
                            rs.getObject("taken_at", LocalDateTime.class), offset == null ? null : ZoneOffset.of(offset),
                            gps ? rs.getDouble("latitude") : null, gps ? rs.getDouble("longitude") : null, 1));
                })
                .list();
        rows.forEach(row -> result.computeIfAbsent(row.ownerId(), k -> new ArrayList<>()).add(row.metadata()));
        return result;
    }

    /** Whether any photo of the batch has a capture time without a known UTC offset. */
    public boolean hasUnknownOffset(long userId, long batchId) {
        return jdbc.sql("""
                        SELECT COUNT(*) FROM photo
                        WHERE user_id = :u AND batch_id = :b AND taken_at IS NOT NULL AND taken_offset IS NULL
                        """)
                .param("u", userId)
                .param("b", batchId)
                .query(Long.class)
                .single() > 0;
    }

    /** Photos per visit id in display order. Every requested id has an entry (possibly empty). */
    public Map<Long, List<PhotoDto>> byVisitIds(long userId, Collection<Long> visitIds) {
        Map<Long, List<PhotoDto>> result = new LinkedHashMap<>();
        visitIds.forEach(id -> result.put(id, new ArrayList<>()));
        if (visitIds.isEmpty()) {
            return result;
        }
        List<Owned> rows = jdbc.sql("""
                        SELECT vp.visit_id, p.id, p.original_name, p.width, p.height,
                               p.taken_at, p.taken_offset, p.latitude
                        FROM visit_photo vp JOIN photo p ON p.id = vp.photo_id
                        WHERE vp.visit_id IN (:ids) AND p.user_id = :u
                        ORDER BY vp.visit_id, vp.display_order, p.id
                        """)
                .param("ids", visitIds)
                .param("u", userId)
                .query((rs, n) -> new Owned(rs.getLong("visit_id"), toDto(rs)))
                .list();
        rows.forEach(row -> result.computeIfAbsent(row.ownerId(), k -> new ArrayList<>()).add(row.photo()));
        return result;
    }
}
