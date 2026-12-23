package com.visitlog.api.journal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.visitlog.api.ai.QueryInterpreter;
import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.Inputs;
import com.visitlog.api.common.PageQuery;

@Service
public class DayJournalService {

    private static final String SELECT = "SELECT local_date, version, title, body, mood FROM day_journal WHERE user_id = :user";
    private static final Set<String> MOODS = Set.of("LOVED", "JOYFUL", "EXCITED", "CALM", "NEUTRAL", "DISAPPOINTED",
            "SAD", "TIRED");

    private final JdbcClient jdbc;
    private final QueryInterpreter interpreter;

    DayJournalService(JdbcClient jdbc, QueryInterpreter interpreter) {
        this.jdbc = jdbc;
        this.interpreter = interpreter;
    }

    public record Journal(String localDate, int version, String title, String body, String mood) {
        private static Journal map(ResultSet row, int number) throws SQLException {
            return new Journal(row.getObject("local_date", LocalDate.class).toString(), row.getInt("version"),
                    row.getString("title"), row.getString("body"), row.getString("mood"));
        }
    }

    public record PutJournal(Integer version, String title, String body, String mood) {
    }

    LocalDate parseDay(String raw) {
        LocalDate date = Inputs.parseDate(raw, "localDate");
        if (date == null || date.getYear() < 1000 || date.getYear() > 9999) {
            throw ApiException.validation("일기를 작성할 날짜가 필요합니다.");
        }
        return date;
    }

    private record DateRange(LocalDate from, LocalDate to) {
    }

    private DateRange range(String from, String to) {
        LocalDate first = from == null ? null : parseDay(from);
        LocalDate last = to == null ? null : parseDay(to);
        if (first != null && last != null && first.isAfter(last)) {
            throw ApiException.validation("from은 to보다 늦을 수 없습니다.");
        }
        return new DateRange(first, last);
    }

    public List<Journal> list(long userId, String from, String to) {
        DateRange range = range(from, to);
        StringBuilder sql = new StringBuilder(SELECT);
        Map<String, Object> params = new HashMap<>();
        params.put("user", userId);
        appendRange(sql, params, range);
        return jdbc.sql(sql.append(" ORDER BY local_date").toString()).params(params).query(Journal::map).list();
    }

    /**
     * With {@code ai}, a search also matches the AI's related terms for the text (the same interpretation the
     * visit search uses, stored once per text), e.g. 고기 → 삼겹살. Results stay in date order.
     */
    PageQuery.Page<Journal> page(long userId, PageQuery page, String cursor, String from, String to, String q,
                                 boolean ai) {
        DateRange range = range(from, to);
        String query = QueryInterpreter.normalize(q);
        String scope = "journals|" + userId + "|" + range.from() + "|" + range.to() + "|" + PageQuery.queryScope(query)
                + (ai ? "|ai" : "");
        String key = page.key(cursor, scope);
        StringBuilder sql = new StringBuilder(SELECT);
        Map<String, Object> params = new HashMap<>();
        params.put("user", userId);
        params.put("limit", page.limit() + 1);
        appendRange(sql, params, range);
        if (query != null) {
            List<String> terms = ai ? interpreter.interpret(query).terms() : List.of();
            appendSearch(sql, params, query, terms);
        }
        if (key != null) {
            if (!key.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                throw PageQuery.invalidCursor();
            }
            sql.append(" AND local_date").append(page.comparison()).append(":cursorDate");
            params.put("cursorDate", parseDay(key));
        }
        sql.append(" ORDER BY local_date").append(page.direction()).append(" LIMIT :limit");
        List<Journal> rows = jdbc.sql(sql.toString()).params(params).query(Journal::map).list();
        boolean hasMore = rows.size() > page.limit();
        List<Journal> items = hasMore ? rows.subList(0, page.limit()) : rows;
        return new PageQuery.Page<>(items, hasMore ? page.cursor(scope, items.getLast().localDate()) : null);
    }

    /** Title or body containing the text or one of the related terms (case-insensitive, LIKE wildcards escaped). */
    private static void appendSearch(StringBuilder sql, Map<String, Object> params, String query, List<String> terms) {
        List<String> words = new java.util.ArrayList<>();
        words.add(query);
        terms.stream().filter(term -> term != null && !term.isBlank()).limit(10).forEach(words::add);
        sql.append(" AND (");
        for (int i = 0; i < words.size(); i++) {
            String name = "q" + i;
            params.put(name, PageQuery.likePattern(words.get(i)));
            sql.append(i == 0 ? "" : " OR ").append("LOWER(title) LIKE :").append(name).append(" ESCAPE '!' OR LOWER(body) LIKE :")
                    .append(name).append(" ESCAPE '!'");
        }
        sql.append(")");
    }

    private static void appendRange(StringBuilder sql, Map<String, Object> params, DateRange range) {
        if (range.from() != null) {
            sql.append(" AND local_date >= :from");
            params.put("from", range.from());
        }
        if (range.to() != null) {
            sql.append(" AND local_date <= :to");
            params.put("to", range.to());
        }
    }

    Journal get(long userId, LocalDate day) {
        return jdbc.sql(SELECT + " AND local_date = :day")
                .param("user", userId).param("day", day).query(Journal::map)
                .optional().orElseThrow(ApiException::notFound);
    }

    @Transactional
    public Journal save(long userId, LocalDate day, PutJournal request) {
        String title = Inputs.optionalText(request.title(), 100, "제목");
        String body = Inputs.optionalText(request.body(), 4000, "내용");
        String mood = request.mood();
        if (mood == null || !MOODS.contains(mood)) {
            throw ApiException.validation("오늘의 감정을 목록에서 골라 주세요.");
        }
        if (title == null) {
            throw ApiException.validation("제목을 입력해 주세요.");
        }

        Integer version = request.version();
        if (version == null) {
            try {
                jdbc.sql("""
                        INSERT INTO day_journal (user_id, local_date, title, body, mood, updated_at)
                        VALUES (:user, :day, :title, :body, :mood, :now)
                        """)
                        .param("user", userId).param("day", day).param("title", title, Types.VARCHAR)
                        .param("body", body, Types.VARCHAR).param("mood", mood, Types.VARCHAR)
                        .param("now", Inputs.nowUtc()).update();
            } catch (DuplicateKeyException e) {
                throw ApiException.versionConflict();
            }
            return new Journal(day.toString(), 0, title, body, mood);
        }

        if (version < 0) {
            throw ApiException.validation("version은 0 이상이어야 합니다.");
        }
        int changed = jdbc.sql("""
                UPDATE day_journal SET title = :title, body = :body, mood = :mood, updated_at = :now, version = version + 1
                WHERE user_id = :user AND local_date = :day AND version = :version
                """)
                .param("user", userId).param("day", day).param("title", title, Types.VARCHAR)
                .param("body", body, Types.VARCHAR).param("mood", mood, Types.VARCHAR)
                .param("now", Inputs.nowUtc()).param("version", version).update();
        if (changed == 0) {
            rejectMissingOrStale(userId, day);
        }
        return new Journal(day.toString(), version + 1, title, body, mood);
    }

    @Transactional
    public void delete(long userId, LocalDate day, int version) {
        if (version < 0) {
            throw ApiException.validation("version은 0 이상이어야 합니다.");
        }
        int changed = jdbc.sql("DELETE FROM day_journal WHERE user_id = :user AND local_date = :day AND version = :version")
                .param("user", userId).param("day", day).param("version", version).update();
        if (changed == 0) {
            rejectMissingOrStale(userId, day);
        }
    }

    private void rejectMissingOrStale(long userId, LocalDate day) {
        get(userId, day);
        throw ApiException.versionConflict();
    }
}
