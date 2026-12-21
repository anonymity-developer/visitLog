package com.visitlog.api.visit;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.Inputs;
import com.visitlog.api.photo.PhotoDto;

@RestController
public class RecentVisitController {

    private final JdbcClient jdbc;

    public RecentVisitController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record RecentVisit(long id, String localDate, String localTime, String placeName, String note,
                       String coverThumbnailUrl) {
    }

    @GetMapping("/api/v1/visits/recent")
    public List<RecentVisit> list(CurrentUser user, @RequestParam(name = "limit", defaultValue = "8") int limit) {
        if (limit < 1 || limit > 8) {
            throw ApiException.validation("limit은 1~8 사이여야 합니다.");
        }
        return jdbc.sql("""
                SELECT v.id, v.local_date, v.local_time, v.note, p.name AS place_name,
                       (SELECT vp.photo_id FROM visit_photo vp
                        JOIN photo ph ON ph.id = vp.photo_id AND ph.user_id = v.user_id
                        WHERE vp.visit_id = v.id ORDER BY vp.display_order, vp.photo_id LIMIT 1) AS cover_id
                FROM visit v LEFT JOIN place p ON p.id = v.place_id AND p.user_id = v.user_id
                WHERE v.user_id = :user AND v.local_date IS NOT NULL
                ORDER BY v.local_date DESC, (v.local_time IS NULL), v.local_time DESC, v.id DESC
                LIMIT :limit
                """).param("user", user.id()).param("limit", limit).query((rs, row) -> {
                    Long coverId = rs.getObject("cover_id", Long.class);
                    return new RecentVisit(rs.getLong("id"), Inputs.formatDate(rs.getObject("local_date", LocalDate.class)),
                            Inputs.formatTime(rs.getObject("local_time", LocalTime.class)), rs.getString("place_name"),
                            rs.getString("note"), coverId == null ? null : PhotoDto.thumbnailUrl(coverId));
                }).list();
    }
}
