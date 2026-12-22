package com.visitlog.api.visit;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.visitlog.api.ai.KeywordQueries;
import com.visitlog.api.ai.QueryInterpreter;
import com.visitlog.api.ai.VisitKeywordDto;
import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.Inputs;
import com.visitlog.api.common.PageQuery;
import com.visitlog.api.common.RatingInput;
import com.visitlog.api.photo.PhotoDto;
import com.visitlog.api.photo.PhotoQueries;
import com.visitlog.api.photo.PhotoStorage;
import com.visitlog.api.place.PlaceDto;
import com.visitlog.api.place.PlaceService;

@Service
public class VisitService {

    private static final String COLUMNS =
            "id, version, source_draft_id, place_id, local_date, local_time, companion, note, rating";
    /** Timeline order: local date, then local time, then id; unknown values last. Works on MySQL and H2. */
    private static final String ORDER =
            " ORDER BY (local_date IS NULL), local_date, (local_time IS NULL), local_time, id";

    private final JdbcClient jdbc;
    private final PhotoQueries photos;
    private final PlaceService places;
    private final PhotoStorage storage;
    private final TransactionTemplate tx;
    private final KeywordQueries keywords;
    private final QueryInterpreter interpreter;

    public VisitService(JdbcClient jdbc, PlatformTransactionManager transactionManager, PhotoQueries photos,
                        PlaceService places, PhotoStorage storage, KeywordQueries keywords,
                        QueryInterpreter interpreter) {
        this.jdbc = jdbc;
        this.keywords = keywords;
        this.interpreter = interpreter;
        this.tx = new TransactionTemplate(transactionManager);
        this.storage = storage;
        this.photos = photos;
        this.places = places;
    }

    record VisitRow(long id, int version, long sourceDraftId, Long placeId, LocalDate localDate, LocalTime localTime,
                    String companion, String note, Integer rating) {

        static VisitRow map(ResultSet rs, int rowNum) throws SQLException {
            return new VisitRow(rs.getLong("id"), rs.getInt("version"), rs.getLong("source_draft_id"),
                    rs.getObject("place_id", Long.class), rs.getObject("local_date", LocalDate.class),
                    rs.getObject("local_time", LocalTime.class), rs.getString("companion"), rs.getString("note"),
                    rs.getObject("rating", Integer.class));
        }
    }

    private record Range(LocalDate from, LocalDate to) {
    }

    private record VisitPosition(LocalDate localDate, LocalTime localTime, long id) {

        static VisitPosition parse(String key) {
            String[] fields = key.split(",", -1);
            if (fields.length != 3) {
                throw PageQuery.invalidCursor();
            }
            try {
                long id = Long.parseLong(fields[2]);
                if (id < 1) {
                    throw PageQuery.invalidCursor();
                }
                return new VisitPosition(fields[0].isEmpty() ? null : LocalDate.parse(fields[0]),
                        fields[1].isEmpty() ? null : LocalTime.parse(fields[1]), id);
            } catch (java.time.format.DateTimeParseException | NumberFormatException e) {
                throw PageQuery.invalidCursor();
            }
        }

        static String key(VisitRow row) {
            return Objects.toString(row.localDate(), "") + "," + Objects.toString(row.localTime(), "") + "," + row.id();
        }
    }

    public PageQuery.Page<VisitDto> page(CurrentUser user, PageQuery page, String cursor,
                                         String from, String to, String dates, String q) {
        Range range = range(from, to);
        boolean unknown = switch (dates == null ? "all" : dates) {
            case "all" -> false;
            case "unknown" -> true;
            default -> throw ApiException.validation("dates는 all 또는 unknown이어야 합니다.");
        };
        if (unknown && (range.from() != null || range.to() != null)) {
            throw ApiException.validation("날짜 미상 조회에는 기간을 지정할 수 없습니다.");
        }
        String query = QueryInterpreter.normalize(q);

        String scope = "visits|" + user.id() + "|" + unknown + "|" + range.from() + "|" + range.to()
                + "|" + PageQuery.queryScope(query);
        String key = page.key(cursor, scope);
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM visit WHERE user_id = :u");
        Map<String, Object> params = new HashMap<>();
        params.put("u", user.id());
        params.put("limit", page.limit() + 1);
        appendRange(sql, params, range, "");
        if (unknown) {
            sql.append(" AND local_date IS NULL");
        }
        if (query != null) {
            appendSearch(sql, params, query, interpreter.interpret(query));
        }
        if (key != null) {
            VisitPosition position = VisitPosition.parse(key);
            if ((unknown && position.localDate() != null) ||
                    (position.localDate() == null && (range.from() != null || range.to() != null))) {
                throw PageQuery.invalidCursor();
            }
            appendSeek(sql, params, position, page.comparison());
        }
        String direction = page.direction();
        sql.append(" ORDER BY (local_date IS NULL), local_date").append(direction)
                .append(", (local_time IS NULL), local_time").append(direction)
                .append(", id").append(direction).append(" LIMIT :limit");
        List<VisitRow> rows = jdbc.sql(sql.toString()).params(params).query(VisitRow::map).list();
        boolean hasMore = rows.size() > page.limit();
        List<VisitRow> items = hasMore ? rows.subList(0, page.limit()) : rows;
        String next = hasMore ? page.cursor(scope, VisitPosition.key(items.getLast())) : null;
        return new PageQuery.Page<>(assemble(user.id(), items), next);
    }

    /**
     * Place name, note or companion containing the text (case-insensitive, LIKE wildcards escaped), or any of the
     * interpreted keywords. Columns are those of {@code visit} without an alias.
     */
    private static void appendSearch(StringBuilder sql, Map<String, Object> params, String query, List<String> codes) {
        params.put("q", PageQuery.likePattern(query));
        sql.append(" AND (LOWER(note) LIKE :q ESCAPE '!' OR LOWER(companion) LIKE :q ESCAPE '!'")
                .append(" OR EXISTS (SELECT 1 FROM place sp WHERE sp.id = visit.place_id AND sp.user_id = visit.user_id")
                .append(" AND LOWER(sp.name) LIKE :q ESCAPE '!')");
        if (!codes.isEmpty()) {
            params.put("codes", codes);
            sql.append(" OR EXISTS (SELECT 1 FROM visit_keyword sk WHERE sk.visit_id = visit.id AND sk.keyword IN (:codes))");
        }
        sql.append(")");
    }

    private static void appendSeek(StringBuilder sql, Map<String, Object> params, VisitPosition position,
                                   String comparison) {
        params.put("cursorId", position.id());
        String afterTime = "local_time IS NULL AND id" + comparison + ":cursorId";
        if (position.localTime() != null) {
            params.put("cursorTime", position.localTime());
            afterTime = "local_time" + comparison + ":cursorTime OR local_time IS NULL"
                    + " OR (local_time = :cursorTime AND id" + comparison + ":cursorId)";
        }
        if (position.localDate() == null) {
            sql.append(" AND local_date IS NULL AND (").append(afterTime).append(")");
        } else {
            params.put("cursorDate", position.localDate());
            sql.append(" AND (local_date").append(comparison).append(":cursorDate OR local_date IS NULL")
                    .append(" OR (local_date = :cursorDate AND (").append(afterTime).append(")))");
        }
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

    /** Visits keyed by source draft id; drafts without a visit are absent. */
    public Map<Long, VisitDto> bySourceDrafts(long userId, Collection<Long> draftIds) {
        Map<Long, VisitDto> result = new HashMap<>();
        if (draftIds.isEmpty()) {
            return result;
        }
        List<VisitRow> rows = jdbc.sql("SELECT " + COLUMNS
                        + " FROM visit WHERE user_id = :u AND source_draft_id IN (:ids)")
                .param("u", userId)
                .param("ids", draftIds)
                .query(VisitRow::map)
                .list();
        assemble(userId, rows).forEach(visit -> result.put(visit.sourceDraftId(), visit));
        return result;
    }

    // ---------------------------------------------------------------- edit / delete

    public VisitDto update(CurrentUser user, long visitId, UpdateVisitRequest request) {
        if (request == null || request.version() == null) {
            throw ApiException.validation("version이 필요합니다.");
        }
        LocalDate localDate = Inputs.parseDate(request.localDate(), "localDate");
        // Like confirmation, an edit keeps the visit dated; legacy undated visits get a date when edited.
        if (localDate == null) {
            throw ApiException.validation("날짜를 입력해 주세요.");
        }
        LocalTime localTime = Inputs.parseTime(request.localTime(), "localTime");
        String companion = Inputs.optionalText(request.companion(), Inputs.COMPANION_MAX, "companion");
        String note = Inputs.optionalText(request.note(), Inputs.NOTE_MAX, "note");
        Integer rating = RatingInput.parse(request.rating());

        requireVisit(user.id(), visitId);
        if (request.placeId() != null) {
            places.requireOwned(user.id(), request.placeId());
        }

        // The response is read in the same transaction, so it is exactly the version this request wrote.
        return tx.execute(status -> {
            int updated = jdbc.sql("""
                            UPDATE visit
                            SET local_date = :d, local_time = :t, place_id = :p, companion = :c, note = :n,
                                rating = CASE WHEN :hasRating THEN :rating ELSE rating END,
                                version = version + 1
                            WHERE id = :id AND user_id = :u AND version = :v
                            """)
                    .param("d", localDate, Types.DATE)
                    .param("t", localTime, Types.TIME)
                    .param("p", request.placeId(), Types.BIGINT)
                    .param("c", companion, Types.VARCHAR)
                    .param("n", note, Types.VARCHAR)
                    .param("hasRating", request.rating() != null)
                    .param("rating", rating, Types.INTEGER)
                    .param("id", visitId)
                    .param("u", user.id())
                    .param("v", request.version())
                    .update();
            if (updated == 0) {
                throw missingOrStale(user.id(), visitId);
            }
            return get(user.id(), visitId);
        });
    }

    /**
     * Deletes the visit with its source draft and photos. Files are removed after the commit; whatever
     * cannot be removed then is no longer referenced and is picked up by the orphan cleanup.
     */
    public void delete(CurrentUser user, long visitId, int version) {
        List<String> keys = tx.execute(status -> {
            // Row lock: a concurrent PATCH or DELETE waits here and then sees the new version or no row.
            VisitRow visit = jdbc.sql("SELECT " + COLUMNS + " FROM visit WHERE id = :id AND user_id = :u FOR UPDATE")
                    .param("id", visitId)
                    .param("u", user.id())
                    .query(VisitRow::map)
                    .optional()
                    .orElseThrow(ApiException::notFound);
            if (visit.version() != version) {
                throw ApiException.versionConflict();
            }
            long batchId = jdbc.sql("SELECT batch_id FROM visit_draft WHERE id = :d AND user_id = :u")
                    .param("d", visit.sourceDraftId()).param("u", user.id()).query(Long.class).single();
            // Hold the same batch lock as analysis publication before removing any photo data.
            jdbc.sql("SELECT id FROM upload_batch WHERE id = :b AND user_id = :u FOR UPDATE")
                    .param("b", batchId).param("u", user.id()).query(Long.class).single();
            record StoredPhoto(long id, String storageKey, String thumbnailKey) {
            }
            List<StoredPhoto> stored = jdbc.sql("""
                            SELECT p.id, p.storage_key, p.thumbnail_key
                            FROM visit_photo vp JOIN photo p ON p.id = vp.photo_id
                            WHERE vp.visit_id = :v AND p.user_id = :u
                            """)
                    .param("v", visitId)
                    .param("u", user.id())
                    .query((rs, n) -> new StoredPhoto(rs.getLong("id"), rs.getString("storage_key"),
                            rs.getString("thumbnail_key")))
                    .list();
            jdbc.sql("DELETE FROM visit_photo WHERE visit_id = :v").param("v", visitId).update();
            jdbc.sql("DELETE FROM visit WHERE id = :v AND user_id = :u")
                    .param("v", visitId).param("u", user.id()).update();
            jdbc.sql("DELETE FROM draft_photo WHERE draft_id = :d").param("d", visit.sourceDraftId()).update();
            jdbc.sql("DELETE FROM visit_draft WHERE id = :d AND user_id = :u")
                    .param("d", visit.sourceDraftId()).param("u", user.id()).update();
            if (!stored.isEmpty()) {
                jdbc.sql("DELETE FROM photo WHERE id IN (:ids) AND user_id = :u")
                        .param("ids", stored.stream().map(StoredPhoto::id).toList())
                        .param("u", user.id())
                        .update();
                jdbc.sql("""
                        UPDATE analysis_job SET proposal = NULL, proposed_drafts = 0
                        WHERE batch_id = :b AND proposal IS NOT NULL
                        """).param("b", batchId).update();
            }
            return stored.stream().flatMap(p -> Stream.of(p.storageKey(), p.thumbnailKey())).toList();
        });
        Objects.requireNonNull(keys).forEach(storage::deleteQuietly);
    }

    private void requireVisit(long userId, long visitId) {
        if (!exists(userId, visitId)) {
            throw ApiException.notFound();
        }
    }

    private ApiException missingOrStale(long userId, long visitId) {
        return exists(userId, visitId) ? ApiException.versionConflict() : ApiException.notFound();
    }

    private boolean exists(long userId, long visitId) {
        return jdbc.sql("SELECT id FROM visit WHERE id = :id AND user_id = :u")
                .param("id", visitId)
                .param("u", userId)
                .query(Long.class)
                .optional()
                .isPresent();
    }

    // ---------------------------------------------------------------- map

    public List<MapPinDto> map(CurrentUser user, String fromRaw, String toRaw) {
        Range range = range(fromRaw, toRaw);
        StringBuilder sql = new StringBuilder("""
                SELECT v.id, v.local_date, v.local_time, v.rating,
                       p.id AS p_id, p.name AS p_name, p.latitude AS p_latitude, p.longitude AS p_longitude,
                       p.provider AS p_provider, p.provider_place_id AS p_provider_place_id, p.address AS p_address
                FROM visit v JOIN place p ON p.id = v.place_id AND p.user_id = v.user_id
                WHERE v.user_id = :u AND p.latitude IS NOT NULL AND p.longitude IS NOT NULL
                """);
        Map<String, Object> params = new HashMap<>();
        params.put("u", user.id());
        appendRange(sql, params, range, "v.");
        sql.append(" ORDER BY (v.local_date IS NULL), v.local_date, (v.local_time IS NULL), v.local_time, v.id");

        record PinRow(long visitId, LocalDate localDate, LocalTime localTime, Integer rating, PlaceDto place) {
        }
        List<PinRow> rows = jdbc.sql(sql.toString()).params(params)
                .query((rs, n) -> new PinRow(rs.getLong("id"), rs.getObject("local_date", LocalDate.class),
                        rs.getObject("local_time", LocalTime.class), rs.getObject("rating", Integer.class),
                        PlaceDto.mapLinked(rs, "p_")))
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
                            Inputs.formatTime(row.localTime()), cover, row.rating()));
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
        List<Long> ids = rows.stream().map(VisitRow::id).toList();
        Map<Long, List<PhotoDto>> photosByVisit = photos.byVisitIds(userId, ids);
        Map<Long, List<VisitKeywordDto>> keywordsByVisit = keywords.byVisitIds(userId, ids);
        Map<Long, String> statusByVisit = keywords.statusByVisitIds(userId, ids);
        return rows.stream()
                .map(row -> new VisitDto(row.id(), row.version(), Inputs.formatDate(row.localDate()),
                        Inputs.formatTime(row.localTime()),
                        row.placeId() == null ? null : placeById.get(row.placeId()),
                        row.companion(), row.note(), row.rating(),
                        photosByVisit.getOrDefault(row.id(), List.of()), row.sourceDraftId(),
                        keywordsByVisit.getOrDefault(row.id(), List.of()), statusByVisit.get(row.id())))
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

    /** Any bound excludes visits with an unknown date, because NULL never satisfies the comparison. */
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
