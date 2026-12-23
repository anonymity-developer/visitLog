package com.visitlog.api.visit;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.CurrentUser;

/** All-time totals for the home "내 기록" card: places visited, photos kept in visits, days with a journal. */
@RestController
public class RecordSummaryController {

    private final JdbcClient jdbc;

    public RecordSummaryController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record RecordSummary(long placeCount, long photoCount, long journalCount) {
    }

    @GetMapping("/api/v1/me/summary")
    public RecordSummary summary(CurrentUser user) {
        return jdbc.sql("""
                SELECT
                  (SELECT COUNT(DISTINCT v.place_id) FROM visit v
                   WHERE v.user_id = :u AND v.place_id IS NOT NULL) AS places,
                  (SELECT COUNT(*) FROM visit_photo vp JOIN visit v ON v.id = vp.visit_id
                   WHERE v.user_id = :u) AS photos,
                  (SELECT COUNT(*) FROM day_journal j WHERE j.user_id = :u) AS journals
                """).param("u", user.id())
                .query((rs, row) -> new RecordSummary(rs.getLong("places"), rs.getLong("photos"), rs.getLong("journals")))
                .single();
    }
}
