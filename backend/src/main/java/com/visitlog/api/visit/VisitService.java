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

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.visitlog.api.ai.GeminiClient;
import com.visitlog.api.ai.QueryInterpreter;
import com.visitlog.api.ai.QueryInterpreter.Interpretation;
import com.visitlog.api.ai.Vectors;
import com.visitlog.api.ai.VisitTagging;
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
    private final QueryInterpreter interpreter;
    private final VisitTagging tagging;
    private final GeminiClient gemini;
    private final double minSimilarity;
    private final double relativeMargin;

    /** Search results are ranked in memory; a search returns at most this many visits over all its pages. */
    static final int SEARCH_RESULTS_MAX = 200;
    /** At most this many visits are added by vector similarity alone. */
    static final int VECTOR_RESULTS_MAX = 30;

    public VisitService(JdbcClient jdbc, PlatformTransactionManager transactionManager, PhotoQueries photos,
                        PlaceService places, PhotoStorage storage, QueryInterpreter interpreter,
                        VisitTagging tagging, GeminiClient gemini,
                        @Value("${visitlog.ai.embedding.min-similarity:0.65}") double minSimilarity,
                        @Value("${visitlog.ai.embedding.relative-margin:0.05}") double relativeMargin) {
        this.jdbc = jdbc;
        this.interpreter = interpreter;
        this.tagging = tagging;
        this.gemini = gemini;
        this.minSimilarity = minSimilarity;
        this.relativeMargin = relativeMargin;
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
        return page(user, page, cursor, from, to, dates, q, true);
    }

    /**
     * {@code ai=false} answers a search from content text and stored tags only (tiers 1-2, no model call), so the
     * client can show those at once and then ask again with AI; the first ranks of both answers are the same.
     */
    public PageQuery.Page<VisitDto> page(CurrentUser user, PageQuery page, String cursor,
                                         String from, String to, String dates, String q, boolean ai) {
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
                + "|" + PageQuery.queryScope(query) + (query != null && !ai ? "|text" : "");
        String key = page.key(cursor, scope);
        if (query != null) {
            return search(user.id(), page, scope, key, range, unknown, query, ai);
        }
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM visit WHERE user_id = :u");
        Map<String, Object> params = new HashMap<>();
        params.put("u", user.id());
        params.put("limit", page.limit() + 1);
        appendRange(sql, params, range, "");
        if (unknown) {
            sql.append(" AND local_date IS NULL");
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

    // ---------------------------------------------------------------- search

    /**
     * Ranked search, best first; inside a tier in the requested date order (vector tier: most similar first).
     * <ol>
     * <li>the text in the place name, note or companion</li>
     * <li>the text in one of the visit's AI search tags</li>
     * <li>an AI-related term ("햄버거" → 피자) in a tag, the place name or the note</li>
     * <li>the visit's AI document embedding close to the query embedding</li>
     * </ol>
     * A visit appears once, in its best tier. Pages are offsets into this ranking (cursor key {@code @offset}).
     */
    private PageQuery.Page<VisitDto> search(long userId, PageQuery page, String scope, String key, Range range,
                                            boolean unknown, String query, boolean ai) {
        int offset = 0;
        if (key != null) {
            if (!key.matches("@[0-9]{1,4}")) {
                throw PageQuery.invalidCursor();
            }
            offset = Integer.parseInt(key.substring(1));
        }
        // Outside any transaction: the model calls can take seconds.
        Interpretation interpretation = ai ? interpreter.interpret(query) : Interpretation.NONE;
        String lowered = query.toLowerCase(java.util.Locale.ROOT);
        List<String> related = interpretation.terms().stream()
                .filter(term -> !term.equals(lowered))
                .toList();

        java.util.LinkedHashSet<Long> ranked = new java.util.LinkedHashSet<>();
        Map<String, Object> params = new HashMap<>();
        params.put("q", PageQuery.likePattern(query));
        ranked.addAll(searchIds(userId, page, range, unknown, params, TEXT_MATCH));
        ranked.addAll(searchIds(userId, page, range, unknown, params,
                "EXISTS (SELECT 1 FROM visit_search_tag st WHERE st.visit_id = visit.id AND LOWER(st.tag) LIKE :q ESCAPE '!')"));
        if (!related.isEmpty()) {
            List<String> conditions = new ArrayList<>();
            for (int i = 0; i < related.size(); i++) {
                String name = "r" + i;
                params.put(name, PageQuery.likePattern(related.get(i)));
                conditions.add(TEXT_MATCH_NO_COMPANION.replace(":q", ":" + name));
                conditions.add("EXISTS (SELECT 1 FROM visit_search_tag st WHERE st.visit_id = visit.id"
                        + " AND LOWER(st.tag) LIKE :" + name + " ESCAPE '!')");
            }
            ranked.addAll(searchIds(userId, page, range, unknown, params, String.join(" OR ", conditions)));
        }
        if (interpretation.vector() != null) {
            ranked.addAll(similarIds(userId, range, unknown, interpretation.vector()));
        }

        List<Long> all = ranked.stream().limit(SEARCH_RESULTS_MAX).toList();
        if (offset > all.size()) {
            throw PageQuery.invalidCursor();
        }
        List<Long> slice = all.subList(offset, Math.min(all.size(), offset + page.limit()));
        String next = offset + slice.size() < all.size() ? page.cursor(scope, "@" + (offset + slice.size())) : null;
        if (slice.isEmpty()) {
            return new PageQuery.Page<>(List.of(), next);
        }
        Map<Long, VisitRow> byId = new HashMap<>();
        jdbc.sql("SELECT " + COLUMNS + " FROM visit WHERE user_id = :u AND id IN (:ids)")
                .param("u", userId).param("ids", slice)
                .query(VisitRow::map).list()
                .forEach(row -> byId.put(row.id(), row));
        // A visit deleted between the ranking and this read is skipped.
        List<VisitRow> rows = slice.stream().map(byId::get).filter(Objects::nonNull).toList();
        return new PageQuery.Page<>(assemble(userId, rows), next);
    }

    /** Text columns of {@code visit} (no alias) containing {@code :q}. */
    private static final String TEXT_MATCH = "LOWER(note) LIKE :q ESCAPE '!' OR LOWER(companion) LIKE :q ESCAPE '!'"
            + " OR EXISTS (SELECT 1 FROM place sp WHERE sp.id = visit.place_id AND sp.user_id = visit.user_id"
            + " AND LOWER(sp.name) LIKE :q ESCAPE '!')";
    /** Related terms are about places and food, so they are not matched against companion names. */
    private static final String TEXT_MATCH_NO_COMPANION = "LOWER(note) LIKE :q ESCAPE '!'"
            + " OR EXISTS (SELECT 1 FROM place sp WHERE sp.id = visit.place_id AND sp.user_id = visit.user_id"
            + " AND LOWER(sp.name) LIKE :q ESCAPE '!')";

    private List<Long> searchIds(long userId, PageQuery page, Range range, boolean unknown,
                                 Map<String, Object> shared, String condition) {
        StringBuilder sql = new StringBuilder("SELECT id FROM visit WHERE user_id = :u");
        Map<String, Object> params = new HashMap<>(shared);
        params.put("u", userId);
        params.put("limit", SEARCH_RESULTS_MAX);
        appendRange(sql, params, range, "");
        if (unknown) {
            sql.append(" AND local_date IS NULL");
        }
        String direction = page.direction();
        sql.append(" AND (").append(condition).append(")")
                .append(" ORDER BY (local_date IS NULL), local_date").append(direction)
                .append(", (local_time IS NULL), local_time").append(direction)
                .append(", id").append(direction).append(" LIMIT :limit");
        return jdbc.sql(sql.toString()).params(params).query(Long.class).list();
    }

    /**
     * Visits whose stored embedding (same model) has cosine similarity of at least {@code minSimilarity} with the
     * query and within {@code relativeMargin} of the best score, most similar first. Embedding scores sit close
     * together, so the relative cut keeps only the clearly closest visits. A user has at most a few thousand
     * visits, so vectors are compared in memory.
     */
    private List<Long> similarIds(long userId, Range range, boolean unknown, float[] query) {
        StringBuilder sql = new StringBuilder("""
                SELECT d.visit_id, d.embedding FROM visit_search_doc d JOIN visit ON visit.id = d.visit_id
                WHERE visit.user_id = :u AND d.embedding_model = :m AND d.embedding IS NOT NULL""");
        Map<String, Object> params = new HashMap<>();
        params.put("u", userId);
        params.put("m", gemini.embeddingModel());
        appendRange(sql, params, range, "visit.");
        if (unknown) {
            sql.append(" AND visit.local_date IS NULL");
        }
        record Scored(long visitId, double score) {
        }
        List<Scored> scored = new ArrayList<>();
        jdbc.sql(sql.toString()).params(params).query(rs -> {
            double score = Vectors.cosine(query, Vectors.fromBytes(rs.getBytes("embedding")));
            if (score >= minSimilarity) {
                scored.add(new Scored(rs.getLong("visit_id"), score));
            }
        });
        double best = scored.stream().mapToDouble(Scored::score).max().orElse(1);
        return scored.stream()
                .filter(item -> item.score() >= best - relativeMargin)
                .sorted(Comparator.comparingDouble(Scored::score).reversed().thenComparingLong(Scored::visitId))
                .limit(VECTOR_RESULTS_MAX)
                .map(Scored::visitId)
                .toList();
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
            record Indexed(Long placeId, String note) {
            }
            Indexed before = jdbc.sql("SELECT place_id, note FROM visit WHERE id = :id AND user_id = :u FOR UPDATE")
                    .param("id", visitId).param("u", user.id())
                    .query((rs, n) -> new Indexed(rs.getObject("place_id", Long.class), rs.getString("note")))
                    .optional().orElseThrow(ApiException::notFound);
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
            // The AI search index is built from the place name, note and photos; index again when those change.
            if (!Objects.equals(before.placeId(), request.placeId()) || !Objects.equals(before.note(), note)) {
                tagging.reset(visitId, VisitTagging.QUEUED);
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
                       p.provider AS p_provider, p.provider_place_id AS p_provider_place_id, p.address AS p_address,
                       p.category_code AS p_category_code, p.category_name AS p_category_name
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
        return rows.stream()
                .map(row -> new VisitDto(row.id(), row.version(), Inputs.formatDate(row.localDate()),
                        Inputs.formatTime(row.localTime()),
                        row.placeId() == null ? null : placeById.get(row.placeId()),
                        row.companion(), row.note(), row.rating(),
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
