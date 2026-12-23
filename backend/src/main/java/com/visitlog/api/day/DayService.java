package com.visitlog.api.day;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.Inputs;
import com.visitlog.api.common.PageQuery;
import com.visitlog.api.journal.DayJournalService;
import com.visitlog.api.journal.DayJournalService.Journal;
import com.visitlog.api.visit.VisitDto;
import com.visitlog.api.visit.VisitService;

/**
 * The Days feed: every local date that has a confirmed visit or a journal, one item per date.
 * Visits without a date are not part of any day.
 */
@Service
public class DayService {

    private final JdbcClient jdbc;
    private final VisitService visits;
    private final DayJournalService journals;

    public DayService(JdbcClient jdbc, VisitService visits, DayJournalService journals) {
        this.jdbc = jdbc;
        this.visits = visits;
        this.journals = journals;
    }

    public PageQuery.Page<DayDto> page(CurrentUser user, PageQuery page, String cursor, String fromRaw, String toRaw) {
        LocalDate from = Inputs.parseDate(fromRaw, "from");
        LocalDate to = Inputs.parseDate(toRaw, "to");
        if (from != null && to != null && from.isAfter(to)) {
            throw ApiException.validation("from은 to보다 늦을 수 없습니다.");
        }
        String scope = "days|" + user.id() + "|" + from + "|" + to;
        String key = page.key(cursor, scope);

        StringBuilder sql = new StringBuilder("""
                SELECT d FROM (
                    SELECT local_date AS d FROM visit WHERE user_id = :u AND local_date IS NOT NULL
                    UNION
                    SELECT local_date AS d FROM day_journal WHERE user_id = :u
                ) days WHERE 1 = 1""");
        Map<String, Object> params = new HashMap<>();
        params.put("u", user.id());
        params.put("limit", page.limit() + 1);
        if (from != null) {
            sql.append(" AND d >= :from");
            params.put("from", from);
        }
        if (to != null) {
            sql.append(" AND d <= :to");
            params.put("to", to);
        }
        if (key != null) {
            LocalDate after;
            try {
                after = LocalDate.parse(key);
            } catch (java.time.format.DateTimeParseException e) {
                throw PageQuery.invalidCursor();
            }
            sql.append(" AND d").append(page.comparison()).append(":cursor");
            params.put("cursor", after);
        }
        sql.append(" ORDER BY d").append(page.direction()).append(" LIMIT :limit");
        List<LocalDate> dates = jdbc.sql(sql.toString()).params(params).query(LocalDate.class).list();
        boolean hasMore = dates.size() > page.limit();
        List<LocalDate> shown = hasMore ? dates.subList(0, page.limit()) : dates;
        if (shown.isEmpty()) {
            return new PageQuery.Page<>(List.of(), null);
        }

        // The page's dates are consecutive among all dates, so the span between them holds no other day.
        LocalDate first = shown.stream().min(LocalDate::compareTo).orElseThrow();
        LocalDate last = shown.stream().max(LocalDate::compareTo).orElseThrow();
        String firstText = Inputs.formatDate(first);
        String lastText = Inputs.formatDate(last);
        Map<String, List<VisitDto>> visitsByDate = new HashMap<>();
        for (VisitDto visit : visits.list(user, firstText, lastText, null)) {
            visitsByDate.computeIfAbsent(visit.localDate(), k -> new ArrayList<>()).add(visit);
        }
        Map<String, Journal> journalByDate = journals.list(user.id(), firstText, lastText).stream()
                .collect(Collectors.toMap(Journal::localDate, Function.identity()));

        List<DayDto> items = shown.stream().map(date -> {
            String text = Inputs.formatDate(date);
            return new DayDto(text, visitsByDate.getOrDefault(text, List.of()), journalByDate.get(text));
        }).toList();
        return new PageQuery.Page<>(items, hasMore ? page.cursor(scope, Inputs.formatDate(shown.getLast())) : null);
    }
}
