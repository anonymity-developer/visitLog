package com.visitlog.api.photo;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Photo reads scoped to the owning user. */
@Component
public class PhotoQueries {

    private final JdbcClient jdbc;

    public PhotoQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private record Owned(long ownerId, PhotoDto photo) {
    }

    public List<PhotoDto> byBatch(long userId, long batchId) {
        return jdbc.sql("""
                        SELECT id, original_name, width, height FROM photo
                        WHERE user_id = :u AND batch_id = :b
                        ORDER BY upload_order, id
                        """)
                .param("u", userId)
                .param("b", batchId)
                .query((rs, n) -> PhotoDto.of(rs.getLong("id"), rs.getString("original_name"),
                        rs.getInt("width"), rs.getInt("height")))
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
                        SELECT dp.draft_id, p.id, p.original_name, p.width, p.height
                        FROM draft_photo dp JOIN photo p ON p.id = dp.photo_id
                        WHERE dp.draft_id IN (:ids) AND p.user_id = :u
                        ORDER BY dp.draft_id, dp.display_order, p.id
                        """)
                .param("ids", draftIds)
                .param("u", userId)
                .query((rs, n) -> new Owned(rs.getLong("draft_id"), PhotoDto.of(rs.getLong("id"),
                        rs.getString("original_name"), rs.getInt("width"), rs.getInt("height"))))
                .list();
        rows.forEach(row -> result.computeIfAbsent(row.ownerId(), k -> new ArrayList<>()).add(row.photo()));
        return result;
    }

    /** Photos per visit id in display order. Every requested id has an entry (possibly empty). */
    public Map<Long, List<PhotoDto>> byVisitIds(long userId, Collection<Long> visitIds) {
        Map<Long, List<PhotoDto>> result = new LinkedHashMap<>();
        visitIds.forEach(id -> result.put(id, new ArrayList<>()));
        if (visitIds.isEmpty()) {
            return result;
        }
        List<Owned> rows = jdbc.sql("""
                        SELECT vp.visit_id, p.id, p.original_name, p.width, p.height
                        FROM visit_photo vp JOIN photo p ON p.id = vp.photo_id
                        WHERE vp.visit_id IN (:ids) AND p.user_id = :u
                        ORDER BY vp.visit_id, vp.display_order, p.id
                        """)
                .param("ids", visitIds)
                .param("u", userId)
                .query((rs, n) -> new Owned(rs.getLong("visit_id"), PhotoDto.of(rs.getLong("id"),
                        rs.getString("original_name"), rs.getInt("width"), rs.getInt("height"))))
                .list();
        rows.forEach(row -> result.computeIfAbsent(row.ownerId(), k -> new ArrayList<>()).add(row.photo()));
        return result;
    }
}
