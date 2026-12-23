package com.visitlog.api.journal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.visitlog.api.ai.AiUnavailableException;
import com.visitlog.api.ai.GeminiClient;
import com.visitlog.api.ai.GeminiClient.DayContext;
import com.visitlog.api.ai.GeminiClient.VisitContext;
import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.Inputs;

/**
 * Builds a short diary draft for one day from the user's confirmed visits (place, time, rating, note, weather and the
 * photos' stored AI tags and scene description), the mood and optional keywords. A day without visits needs keywords
 * and gets an even shorter draft. Nothing is saved. Companion names are never sent, only whether someone came along.
 * The model call runs outside any transaction.
 */
@Service
public class JournalDraftService {

    static final int RATE_LIMIT = 5;
    static final long RATE_WINDOW_MILLIS = 60_000L;
    /** Bounds the prompt size on unusually busy days. */
    static final int MAX_VISITS = 20;
    static final int NOTE_MAX = 500;
    static final int KEYWORDS_MAX = 50;

    private static final Map<String, String> MOODS = Map.of("LOVED", "아주 좋았음", "JOYFUL", "즐거움",
            "EXCITED", "설렘", "CALM", "평온함", "NEUTRAL", "무난함", "DISAPPOINTED", "아쉬움", "SAD", "슬픔",
            "TIRED", "피곤함");

    private final JdbcClient jdbc;
    private final GeminiClient gemini;
    private final Map<Long, Deque<Long>> recentCalls = new HashMap<>();

    JournalDraftService(JdbcClient jdbc, GeminiClient gemini) {
        this.jdbc = jdbc;
        this.gemini = gemini;
    }

    public record Draft(String title, String body) {
    }

    private record VisitRow(long id, LocalTime localTime, String placeName, Integer rating, String note,
                            boolean withCompanion, Integer weatherCode, BigDecimal lowC, BigDecimal highC,
                            String scene) {
    }

    Draft draft(long userId, LocalDate day, String mood, String keywords) {
        if (mood != null && !mood.isBlank() && !MOODS.containsKey(mood)) {
            throw ApiException.validation("mood 값이 올바르지 않습니다.");
        }
        String words = keywords == null || keywords.isBlank() ? null : keywords.strip();
        if (words != null && words.length() > KEYWORDS_MAX) {
            throw ApiException.validation("키워드는 " + KEYWORDS_MAX + "자 이내로 입력해 주세요.");
        }
        if (!gemini.available()) {
            throw ApiException.aiDisabled();
        }
        DayContext context = context(userId, day, mood == null || mood.isBlank() ? null : MOODS.get(mood), words);
        if (context.visits().isEmpty() && words == null) {
            throw ApiException.noVisits();
        }
        acquire(userId);
        try {
            return gemini.draftJournal(context)
                    .map(result -> new Draft(result.title(), result.body()))
                    .orElseThrow(ApiException::aiUnavailable);
        } catch (AiUnavailableException e) {
            throw ApiException.aiUnavailable();
        }
    }

    /** The day's facts; {@code mood} (already in Korean) wins over the saved journal's mood. */
    DayContext context(long userId, LocalDate day, String mood, String keywords) {
        List<VisitRow> rows = jdbc.sql("""
                        SELECT v.id, v.local_time, v.rating, v.note, v.companion, p.name,
                               w.weather_code, w.low_c, w.high_c, d.description
                        FROM visit v
                        LEFT JOIN place p ON p.id = v.place_id AND p.user_id = v.user_id
                        LEFT JOIN visit_search_doc d ON d.visit_id = v.id
                        LEFT JOIN daily_weather w ON w.local_date = v.local_date AND w.fetched_at IS NOT NULL
                            AND w.latitude = ROUND(p.latitude, 2) AND w.longitude = ROUND(p.longitude, 2)
                        WHERE v.user_id = :u AND v.local_date = :d
                        ORDER BY (v.local_time IS NULL), v.local_time, v.id
                        LIMIT :limit
                        """)
                .param("u", userId).param("d", day).param("limit", MAX_VISITS)
                .query((rs, n) -> {
                    String companion = rs.getString("companion");
                    return new VisitRow(rs.getLong("id"), rs.getObject("local_time", LocalTime.class),
                            rs.getString("name"), rs.getObject("rating", Integer.class), rs.getString("note"),
                            companion != null && !companion.isBlank(), rs.getObject("weather_code", Integer.class),
                            rs.getBigDecimal("low_c"), rs.getBigDecimal("high_c"), rs.getString("description"));
                })
                .list();
        Map<Long, List<String>> tags = tags(rows.stream().map(VisitRow::id).toList());
        List<VisitContext> visits = rows.stream()
                .map(row -> new VisitContext(Inputs.formatTime(row.localTime()), row.placeName(),
                        tags.getOrDefault(row.id(), List.of()),
                        row.rating(), shorten(row.note()), row.withCompanion(),
                        weather(row.weatherCode(), row.lowC(), row.highC()),
                        row.scene() == null || row.scene().isBlank() ? null : row.scene()))
                .toList();
        String dayMood = mood != null ? mood
                : jdbc.sql("SELECT mood FROM day_journal WHERE user_id = :u AND local_date = :d")
                        .param("u", userId).param("d", day).query(String.class).optional()
                        .map(MOODS::get).orElse(null);
        return new DayContext(day, dayMood, keywords, visits);
    }

    /** The AI search tags of the given visits (already scoped to the user by the caller), at most five each. */
    private Map<Long, List<String>> tags(List<Long> visitIds) {
        Map<Long, List<String>> result = new HashMap<>();
        if (visitIds.isEmpty()) {
            return result;
        }
        jdbc.sql("SELECT visit_id, tag FROM visit_search_tag WHERE visit_id IN (:ids) ORDER BY visit_id, tag")
                .param("ids", visitIds)
                .query(rs -> {
                    List<String> list = result.computeIfAbsent(rs.getLong("visit_id"), id -> new java.util.ArrayList<>());
                    if (list.size() < 5) {
                        list.add(rs.getString("tag"));
                    }
                });
        return result;
    }

    /** At most {@link #RATE_LIMIT} calls per user in any rolling minute (in memory, per process). */
    private void acquire(long userId) {
        long now = System.currentTimeMillis();
        synchronized (recentCalls) {
            Deque<Long> calls = recentCalls.computeIfAbsent(userId, id -> new ArrayDeque<>());
            while (!calls.isEmpty() && now - calls.peekFirst() >= RATE_WINDOW_MILLIS) {
                calls.pollFirst();
            }
            if (calls.size() >= RATE_LIMIT) {
                throw ApiException.aiRateLimited();
            }
            calls.addLast(now);
            recentCalls.entrySet().removeIf(entry -> entry.getValue().isEmpty());
        }
    }

    private static String shorten(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        return note.length() <= NOTE_MAX ? note : note.substring(0, NOTE_MAX);
    }

    /** WMO weather code as Korean text with the day's range, or null when the cache has no value. */
    static String weather(Integer code, BigDecimal low, BigDecimal high) {
        if (code == null) {
            return null;
        }
        String sky;
        if (code == 0) {
            sky = "맑음";
        } else if (code <= 3) {
            sky = "구름";
        } else if (code == 45 || code == 48) {
            sky = "안개";
        } else if (code >= 51 && code <= 67) {
            sky = "비";
        } else if (code >= 71 && code <= 77) {
            sky = "눈";
        } else if (code >= 80 && code <= 82) {
            sky = "소나기";
        } else if (code == 85 || code == 86) {
            sky = "눈";
        } else if (code >= 95) {
            sky = "뇌우";
        } else {
            sky = "흐림";
        }
        if (low == null || high == null) {
            return sky;
        }
        return sky + ", 최저 " + low.stripTrailingZeros().toPlainString() + "°C / 최고 "
                + high.stripTrailingZeros().toPlainString() + "°C";
    }
}
