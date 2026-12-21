package com.visitlog.api.visit;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.Inputs;
import com.visitlog.api.photo.PhotoDto;
import com.visitlog.api.photo.PhotoQueries;
import com.visitlog.api.place.PlaceDto;
import com.visitlog.api.place.PlaceService;

@Service
public class VisitService {

    private static final String COLUMNS =
            "id, source_draft_id, place_id, local_date, local_time, companion, note";
    /** Timeline order: local date, then local time with unknown time last, then id. Works on MySQL and H2. */
    private static final String ORDER = " ORDER BY local_date, (local_time IS NULL), local_time, id";

    private final JdbcClient jdbc;
    private final PhotoQueries photos;
    private final PlaceService places;

    public VisitService(JdbcClient jdbc, PhotoQueries photos, PlaceService places) {
        this.jdbc = jdbc;
        this.photos = photos;
        this.places = places;
    }

    record VisitRow(long id, long sourceDraftId, Long placeId, LocalDate localDate, LocalTime localTime,
                    String companion, String note) {

        static VisitRow map(ResultSet rs, int rowNum) throws SQLException {
            return new VisitRow(rs.getLong("id"), rs.getLong("source_draft_id"),
                    rs.getObject("place_id", Long.class), rs.getObject("local_date", LocalDate.class),
                    rs.getObject("local_time", LocalTime.class), rs.getString("companion"), rs.getString("note"));
        }
    }

    private record Range(LocalDate from, LocalDate to) {
    }

    public List<VisitDto> list(CurrentUser user, String fromRaw, String toRaw, Long placeId) {
        Range range = range(fromRaw, toRaw);
        if (placeId != null) {
            places.requireOwned(user.id(), placeId);
        }
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM visit WHERE user_id = :u");
        Map<String, Object> params = new HashMap<>();
        params.put("u", user.id());
        appendRange(sql, params, range, "");
        if (placeId != null) {
            sql.append(" AND place_id = :placeId");
            params.put("placeId", placeId);
        }
        sql.append(ORDER);
        List<VisitRow> rows = jdbc.sql(sql.toString()).params(params).query(VisitRow::map).list();
        return assemble(user.id(), rows);
    }

    public VisitDto get(CurrentUser user, long visitId) {
        return get(user.id(), visitId);
    }

    public VisitDto get(long userId, long visitId) {
        VisitRow row = jdbc.sql("SELECT " + COLUMNS + " FROM visit WHERE id = :id AND user_id = :u")
                .param("id", visitId)
                .param("u", userId)
                .query(VisitRow::map)
                .optional()
                .orElseThrow(ApiException::notFound);
        return assemble(userId, List.of(row)).get(0);
    }

    public Optional<VisitDto> findBySourceDraft(long userId, long draftId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM visit WHERE source_draft_id = :d AND user_id = :u")
                .param("d", draftId)
                .param("u", userId)
                .query(VisitRow::map)
                .optional()
                .map(row -> assemble(userId, List.of(row)).get(0));
    }

    public List<MapPinDto> map(CurrentUser user, String fromRaw, String toRaw) {
        Range range = range(fromRaw, toRaw);
        StringBuilder sql = new StringBuilder("""
                SELECT v.id, v.local_date, v.local_time,
                       p.id AS p_id, p.name AS p_name, p.latitude AS p_latitude, p.longitude AS p_longitude
                FROM visit v JOIN place p ON p.id = v.place_id AND p.user_id = v.user_id
                WHERE v.user_id = :u AND p.latitude IS NOT NULL AND p.longitude IS NOT NULL
                """);
        Map<String, Object> params = new HashMap<>();
        params.put("u", user.id());
        appendRange(sql, params, range, "v.");
        sql.append(" ORDER BY v.local_date, (v.local_time IS NULL), v.local_time, v.id");

        record PinRow(long visitId, LocalDate localDate, LocalTime localTime, PlaceDto place) {
        }
        List<PinRow> rows = jdbc.sql(sql.toString()).params(params)
                .query((rs, n) -> new PinRow(rs.getLong("id"), rs.getObject("local_date", LocalDate.class),
                        rs.getObject("local_time", LocalTime.class), PlaceDto.map(rs, "p_")))
                .list();

        Map<Long, List<PhotoDto>> photosByVisit =
                photos.byVisitIds(user.id(), rows.stream().map(PinRow::visitId).toList());
        Map<Long, PlaceDto> placeById = new LinkedHashMap<>();
        Map<Long, List<MapPinDto.MapPinVisitDto>> visitsByPlace = new LinkedHashMap<>();
        for (PinRow row : rows) {
            placeById.putIfAbsent(row.place().id(), row.place());
            List<PhotoDto> visitPhotos = photosByVisit.getOrDefault(row.visitId(), List.of());
            String cover = visitPhotos.isEmpty() ? null : visitPhotos.get(0).thumbnailUrl();
            visitsByPlace.computeIfAbsent(row.place().id(), k -> new ArrayList<>())
                    .add(new MapPinDto.MapPinVisitDto(row.visitId(), Inputs.formatDate(row.localDate()),
                            Inputs.formatTime(row.localTime()), cover));
        }
        return placeById.values().stream()
                .sorted(Comparator.comparing(PlaceDto::name).thenComparingLong(PlaceDto::id))
                .map(place -> {
                    List<MapPinDto.MapPinVisitDto> visits = visitsByPlace.get(place.id());
                    return new MapPinDto(place, visits.size(), visits);
                })
                .toList();
    }

    private List<VisitDto> assemble(long userId, List<VisitRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, PlaceDto> placeById = places.findOwned(userId,
                rows.stream().map(VisitRow::placeId).filter(Objects::nonNull).distinct().toList());
        Map<Long, List<PhotoDto>> photosByVisit = photos.byVisitIds(userId, rows.stream().map(VisitRow::id).toList());
        return rows.stream()
                .map(row -> new VisitDto(row.id(), Inputs.formatDate(row.localDate()),
                        Inputs.formatTime(row.localTime()),
                        row.placeId() == null ? null : placeById.get(row.placeId()),
                        row.companion(), row.note(),
                        photosByVisit.getOrDefault(row.id(), List.of()), row.sourceDraftId()))
                .toList();
    }

    private static Range range(String fromRaw, String toRaw) {
        LocalDate from = Inputs.parseDate(fromRaw, "from");
        LocalDate to = Inputs.parseDate(toRaw, "to");
        if (from != null && to != null && from.isAfter(to)) {
            throw ApiException.validation("from은 to보다 늦을 수 없습니다.");
        }
        return new Range(from, to);
    }

    private static void appendRange(StringBuilder sql, Map<String, Object> params, Range range, String alias) {
        if (range.from() != null) {
            sql.append(" AND ").append(alias).append("local_date >= :from");
            params.put("from", range.from());
        }
        if (range.to() != null) {
            sql.append(" AND ").append(alias).append("local_date <= :to");
            params.put("to", range.to());
        }
    }
}
