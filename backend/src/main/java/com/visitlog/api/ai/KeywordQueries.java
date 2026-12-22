package com.visitlog.api.ai;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Batch reads of visit keywords and classification status, scoped to the owning user. */
@Component
public class KeywordQueries {

    private final JdbcClient jdbc;

    public KeywordQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private record Row(long visitId, Keyword keyword, String source) {
    }

    /** Keywords per visit id in {@link Keyword} order. Every requested id has an entry (possibly empty). */
    public Map<Long, List<VisitKeywordDto>> byVisitIds(long userId, Collection<Long> visitIds) {
        Map<Long, List<VisitKeywordDto>> result = new LinkedHashMap<>();
        visitIds.forEach(id -> result.put(id, new ArrayList<>()));
        if (visitIds.isEmpty()) {
            return result;
        }
        List<Row> rows = jdbc.sql("""
                        SELECT k.visit_id, k.keyword, k.source
                        FROM visit_keyword k JOIN visit v ON v.id = k.visit_id
                        WHERE k.visit_id IN (:ids) AND v.user_id = :u
                        """)
                .param("ids", visitIds)
                .param("u", userId)
                .query((rs, n) -> {
                    long visitId = rs.getLong("visit_id");
                    String source = rs.getString("source");
                    return Keyword.fromCode(rs.getString("keyword")).map(k -> new Row(visitId, k, source)).orElse(null);
                })
                .list();
        rows.stream()
                .filter(java.util.Objects::nonNull)
                .sorted(Comparator.comparingLong(Row::visitId).thenComparing(Row::keyword))
                .forEach(row -> result.computeIfAbsent(row.visitId(), k -> new ArrayList<>())
                        .add(new VisitKeywordDto(row.keyword().code(), row.source())));
        return result;
    }

    /** Classification status per visit id; visits without a queue row are absent. */
    public Map<Long, String> statusByVisitIds(long userId, Collection<Long> visitIds) {
        Map<Long, String> result = new HashMap<>();
        if (visitIds.isEmpty()) {
            return result;
        }
        jdbc.sql("""
                        SELECT t.visit_id, t.status
                        FROM visit_tagging t JOIN visit v ON v.id = t.visit_id
                        WHERE t.visit_id IN (:ids) AND v.user_id = :u
                        """)
                .param("ids", visitIds)
                .param("u", userId)
                .query(rs -> {
                    result.put(rs.getLong("visit_id"), rs.getString("status"));
                });
        return result;
    }
}
