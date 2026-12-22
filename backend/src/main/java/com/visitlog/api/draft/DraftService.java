package com.visitlog.api.draft;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.visitlog.api.ai.VisitTagging;
import com.visitlog.api.analysis.PhotoMetadata;
import com.visitlog.api.analysis.VisitGrouper;
import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.Db;
import com.visitlog.api.common.Inputs;
import com.visitlog.api.common.RatingInput;
import com.visitlog.api.draft.DraftDtos.ConfirmDraftRequest;
import com.visitlog.api.draft.DraftDtos.ConfirmResult;
import com.visitlog.api.draft.DraftDtos.DraftDto;
import com.visitlog.api.draft.DraftDtos.GroupingDto;
import com.visitlog.api.draft.DraftDtos.MovePhotosRequest;
import com.visitlog.api.draft.DraftDtos.UpdateDraftRequest;
import com.visitlog.api.photo.PhotoDto;
import com.visitlog.api.photo.PhotoQueries;
import com.visitlog.api.place.PlaceDto;
import com.visitlog.api.place.PlaceService;
import com.visitlog.api.visit.VisitDto;
import com.visitlog.api.visit.VisitService;

/**
 * Draft editing and confirmation. Every statement is scoped by user_id; edits use a conditional
 * UPDATE on (version, status = 'OPEN') so stale or confirmed drafts are never overwritten.
 */
@Service
public class DraftService {

    static final String OPEN = "OPEN";
    static final String CONFIRMED = "CONFIRMED";
    private static final int MOVE_MAX = 100;
    private static final String COLUMNS =
            "id, batch_id, version, status, local_date, local_time, place_id, companion, note, rating, "
                    + "group_kind, review_reason, group_gap_minutes, group_radius_meters, group_edited";

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final PhotoQueries photos;
    private final PlaceService places;
    private final VisitService visits;
    private final VisitGrouper grouper;
    private final VisitTagging tagging;

    public DraftService(JdbcClient jdbc, PlatformTransactionManager transactionManager, PhotoQueries photos,
                        PlaceService places, VisitService visits, VisitGrouper grouper, VisitTagging tagging) {
        this.tagging = tagging;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.photos = photos;
        this.places = places;
        this.visits = visits;
        this.grouper = grouper;
    }

    record DraftRow(long id, long batchId, int version, String status, LocalDate localDate, LocalTime localTime,
                    Long placeId, String companion, String note, Integer rating, VisitGrouper.Kind groupKind, String reviewReason,
                    int gapMinutes, int radiusMeters, boolean groupEdited) {

        static DraftRow map(ResultSet rs, int rowNum) throws SQLException {
            return new DraftRow(rs.getLong("id"), rs.getLong("batch_id"), rs.getInt("version"),
                    rs.getString("status"), rs.getObject("local_date", LocalDate.class),
                    rs.getObject("local_time", LocalTime.class), rs.getObject("place_id", Long.class),
                    rs.getString("companion"), rs.getString("note"), rs.getObject("rating", Integer.class),
                    VisitGrouper.Kind.valueOf(rs.getString("group_kind")), rs.getString("review_reason"),
                    rs.getInt("group_gap_minutes"), rs.getInt("group_radius_meters"), rs.getBoolean("group_edited"));
        }

        boolean confirmed() {
            return CONFIRMED.equals(status);
        }
    }

    private record PhotoLocation(long photoId, long draftId, String draftStatus) {
    }

    /** Thrown inside a transaction when the conditional confirm UPDATE matched no row. */
    private static final class ConfirmLostException extends RuntimeException {
        ConfirmLostException() {
            super(null, null, false, false);
        }
    }

    // ---------------------------------------------------------------- reads

    public List<DraftDto> listDrafts(CurrentUser user, long batchId) {
        requireBatch(user.id(), batchId);
        return toDtos(user.id(), findDraftsOfBatch(user.id(), batchId));
    }

    // ---------------------------------------------------------------- create / delete

    public DraftDto createDraft(CurrentUser user, long batchId) {
        String batchStatus = jdbc.sql("SELECT status FROM upload_batch WHERE id = :id AND user_id = :u")
                .param("id", batchId).param("u", user.id()).query(String.class).optional()
                .orElseThrow(ApiException::notFound);
        if (!batchStatus.equals("READY")) {
            throw new ApiException(HttpStatus.CONFLICT, "ANALYSIS_PENDING",
                    "첫 분석이 끝난 후 초안을 편집할 수 있습니다.", null);
        }
        LocalDateTime now = Inputs.nowUtc();
        long id = Db.insert(jdbc.sql("""
                        INSERT INTO visit_draft (user_id, batch_id, version, status, created_at, updated_at)
                        VALUES (:u, :b, 0, 'OPEN', :now, :now)
                        """)
                .param("u", user.id())
                .param("b", batchId)
                .param("now", now));
        return getDto(user.id(), id);
    }

    public void deleteDraft(CurrentUser user, long draftId) {
        tx.executeWithoutResult(status -> {
            DraftRow draft = findDraft(user.id(), draftId).orElseThrow(ApiException::notFound);
            if (draft.confirmed()) {
                throw ApiException.draftConfirmed();
            }
            if (photoCount(draftId) > 0) {
                throw ApiException.validation("사진이 있는 초안은 삭제할 수 없습니다. 사진을 먼저 옮기세요.");
            }
            int deleted = jdbc.sql("""
                            DELETE FROM visit_draft
                            WHERE id = :id AND user_id = :u AND status = 'OPEN'
                              AND NOT EXISTS (SELECT 1 FROM draft_photo dp WHERE dp.draft_id = :id)
                            """)
                    .param("id", draftId)
                    .param("u", user.id())
                    .update();
            if (deleted == 0) {
                throw ApiException.versionConflict();
            }
        });
    }

    // ---------------------------------------------------------------- move

    public List<DraftDto> movePhotos(CurrentUser user, long batchId, MovePhotosRequest request) {
        if (request == null || request.targetDraftId() == null || request.targetVersion() == null
                || request.photoIds() == null || request.photoIds().isEmpty()) {
            throw ApiException.validation("photoIds, targetDraftId, targetVersion이 필요합니다.");
        }
        if (request.photoIds().stream().anyMatch(Objects::isNull)) {
            throw ApiException.validation("photoIds에 빈 값이 있습니다.");
        }
        Set<Long> photoIds = new LinkedHashSet<>(request.photoIds());
        if (photoIds.size() > MOVE_MAX) {
            throw ApiException.validation("한 번에 최대 " + MOVE_MAX + "장까지 옮길 수 있습니다.");
        }
        long targetId = request.targetDraftId();
        int targetVersion = request.targetVersion();

        tx.executeWithoutResult(status -> {
            requireBatch(user.id(), batchId);
            DraftRow target = findDraft(user.id(), targetId)
                    .filter(d -> d.batchId() == batchId)
                    .orElseThrow(ApiException::notFound);
            if (target.confirmed()) {
                throw ApiException.draftConfirmed();
            }
            if (target.version() != targetVersion) {
                throw ApiException.versionConflict();
            }

            List<PhotoLocation> locations = jdbc.sql("""
                            SELECT dp.photo_id, dp.draft_id, d.status
                            FROM draft_photo dp
                            JOIN visit_draft d ON d.id = dp.draft_id
                            JOIN photo p ON p.id = dp.photo_id
                            WHERE dp.photo_id IN (:ids) AND d.batch_id = :b AND d.user_id = :u AND p.user_id = :u
                            """)
                    .param("ids", photoIds)
                    .param("b", batchId)
                    .param("u", user.id())
                    .query((rs, n) -> new PhotoLocation(rs.getLong("photo_id"), rs.getLong("draft_id"),
                            rs.getString("status")))
                    .list();
            if (locations.size() != photoIds.size()) {
                throw ApiException.notFound();
            }
            if (locations.stream().anyMatch(l -> CONFIRMED.equals(l.draftStatus()))) {
                throw ApiException.draftConfirmed();
            }

            // Lock every involved draft in ascending id order to avoid deadlocks between opposite moves.
            Set<Long> involved = new TreeSet<>();
            involved.add(targetId);
            locations.forEach(l -> involved.add(l.draftId()));
            boolean anyMoved = locations.stream().anyMatch(l -> l.draftId() != targetId);
            LocalDateTime now = Inputs.nowUtc();
            for (long draftId : involved) {
                boolean isTarget = draftId == targetId;
                int updated = jdbc.sql("UPDATE visit_draft SET version = version + 1, updated_at = :now "
                                + (anyMoved ? ", group_edited = TRUE " : "")
                                + "WHERE id = :id AND user_id = :u AND status = 'OPEN'"
                                + (isTarget ? " AND version = :v" : ""))
                        .param("now", now)
                        .param("id", draftId)
                        .param("u", user.id())
                        .param("v", targetVersion)
                        .update();
                if (updated == 0) {
                    throw conflictFor(user.id(), draftId);
                }
            }

            Map<Long, Long> currentDraft = new HashMap<>();
            locations.forEach(l -> currentDraft.put(l.photoId(), l.draftId()));
            Integer next = jdbc.sql("SELECT COALESCE(MAX(display_order), -1) + 1 FROM draft_photo WHERE draft_id = :d")
                    .param("d", targetId)
                    .query(Integer.class)
                    .single();
            int order = next == null ? 0 : next;
            for (Long photoId : photoIds) {
                long source = currentDraft.get(photoId);
                if (source == targetId) {
                    continue;
                }
                int moved = jdbc.sql("""
                                UPDATE draft_photo SET draft_id = :t, display_order = :o
                                WHERE photo_id = :p AND draft_id = :s
                                """)
                        .param("t", targetId)
                        .param("o", order++)
                        .param("p", photoId)
                        .param("s", source)
                        .update();
                if (moved == 0) {
                    throw ApiException.versionConflict();
                }
            }
            if (anyMoved) {
                fillDateFromPhotos(user.id(), targetId);
                // A source left without photos has nothing to confirm; drop it instead of leaving an empty card.
                for (long draftId : involved) {
                    if (draftId != targetId) {
                        jdbc.sql("""
                                DELETE FROM visit_draft
                                WHERE id = :id AND user_id = :u AND status = 'OPEN'
                                  AND NOT EXISTS (SELECT 1 FROM draft_photo dp WHERE dp.draft_id = :id)
                                """).param("id", draftId).param("u", user.id()).update();
                    }
                }
            }
        });
        return toDtos(user.id(), findDraftsOfBatch(user.id(), batchId));
    }

    /**
     * A draft without a date (e.g. one just split off) takes the date of its earliest photo, and that photo's
     * minute when no time is set either. Dates the user already entered are left alone.
     */
    private void fillDateFromPhotos(long userId, long draftId) {
        LocalDateTime earliest = jdbc.sql("""
                        SELECT MIN(p.taken_at) FROM draft_photo dp JOIN photo p ON p.id = dp.photo_id
                        WHERE dp.draft_id = :d AND p.user_id = :u AND p.taken_at IS NOT NULL
                        """)
                .param("d", draftId).param("u", userId)
                .query(LocalDateTime.class).optional().orElse(null);
        if (earliest == null) {
            return;
        }
        jdbc.sql("""
                        UPDATE visit_draft
                        SET local_time = CASE WHEN local_time IS NULL THEN :time ELSE local_time END,
                            local_date = :date
                        WHERE id = :d AND user_id = :u AND status = 'OPEN' AND local_date IS NULL
                        """)
                .param("date", earliest.toLocalDate(), Types.DATE)
                .param("time", earliest.toLocalTime().truncatedTo(ChronoUnit.MINUTES), Types.TIME)
                .param("d", draftId).param("u", userId)
                .update();
    }

    // ---------------------------------------------------------------- edit

    public DraftDto updateDraft(CurrentUser user, long draftId, UpdateDraftRequest request) {
        if (request == null || request.version() == null) {
            throw ApiException.validation("version이 필요합니다.");
        }
        LocalDate localDate = Inputs.parseDate(request.localDate(), "localDate");
        LocalTime localTime = Inputs.parseTime(request.localTime(), "localTime");
        String companion = Inputs.optionalText(request.companion(), Inputs.COMPANION_MAX, "companion");
        String note = Inputs.optionalText(request.note(), Inputs.NOTE_MAX, "note");
        Integer rating = RatingInput.parse(request.rating());
        int version = request.version();

        tx.executeWithoutResult(status -> {
            DraftRow draft = findDraft(user.id(), draftId).orElseThrow(ApiException::notFound);
            if (draft.confirmed()) {
                throw ApiException.draftConfirmed();
            }
            if (request.placeId() != null) {
                places.requireOwned(user.id(), request.placeId());
            }
            int updated = jdbc.sql("""
                            UPDATE visit_draft
                            SET local_date = :d, local_time = :t, place_id = :p, companion = :c, note = :n,
                                rating = CASE WHEN :hasRating THEN :rating ELSE rating END,
                                version = version + 1, updated_at = :now
                            WHERE id = :id AND user_id = :u AND version = :v AND status = 'OPEN'
                            """)
                    .param("d", localDate, Types.DATE)
                    .param("t", localTime, Types.TIME)
                    .param("p", request.placeId(), Types.BIGINT)
                    .param("c", companion, Types.VARCHAR)
                    .param("n", note, Types.VARCHAR)
                    .param("hasRating", request.rating() != null)
                    .param("rating", rating, Types.INTEGER)
                    .param("now", Inputs.nowUtc())
                    .param("id", draftId)
                    .param("u", user.id())
                    .param("v", version)
                    .update();
            if (updated == 0) {
                throw conflictFor(user.id(), draftId);
            }
        });
        return getDto(user.id(), draftId);
    }

    // ---------------------------------------------------------------- confirm

    public ConfirmResult confirm(CurrentUser user, long draftId, ConfirmDraftRequest request) {
        DraftRow current = findDraft(user.id(), draftId).orElseThrow(ApiException::notFound);
        if (current.confirmed()) {
            return new ConfirmResult(existingVisit(user.id(), draftId), false);
        }
        if (request == null || request.version() == null) {
            throw ApiException.validation("version이 필요합니다.");
        }
        int version = request.version();
        Long visitId;
        try {
            visitId = tx.execute(status -> {
                DraftRow draft = findDraft(user.id(), draftId).orElseThrow(ApiException::notFound);
                if (draft.confirmed()) {
                    throw new ConfirmLostException();
                }
                if (draft.version() != version) {
                    throw ApiException.versionConflict();
                }
                if (photoCount(draftId) == 0) {
                    throw ApiException.validation("사진이 1장 이상 있어야 확정할 수 있습니다.");
                }
                if (draft.localDate() == null) {
                    throw ApiException.validation("방문 날짜를 입력해야 확정할 수 있습니다.");
                }
                // The conditional UPDATE is the serialization point: only one request flips OPEN -> CONFIRMED.
                int updated = jdbc.sql("""
                                UPDATE visit_draft SET status = 'CONFIRMED', version = version + 1, updated_at = :now
                                WHERE id = :id AND user_id = :u AND version = :v AND status = 'OPEN'
                                """)
                        .param("now", Inputs.nowUtc())
                        .param("id", draftId)
                        .param("u", user.id())
                        .param("v", version)
                        .update();
                if (updated == 0) {
                    throw new ConfirmLostException();
                }
                long id = Db.insert(jdbc.sql("""
                                INSERT INTO visit (user_id, source_draft_id, place_id, local_date, local_time,
                                                   companion, note, rating, created_at)
                                VALUES (:u, :d, :p, :date, :time, :c, :n, :rating, :now)
                                """)
                        .param("u", user.id())
                        .param("d", draftId)
                        .param("p", draft.placeId(), Types.BIGINT)
                        .param("date", draft.localDate(), Types.DATE)
                        .param("time", draft.localTime(), Types.TIME)
                        .param("c", draft.companion(), Types.VARCHAR)
                        .param("n", draft.note(), Types.VARCHAR)
                        .param("rating", draft.rating(), Types.INTEGER)
                        .param("now", Inputs.nowUtc()));
                // Keyword classification is queued with the visit; the worker calls the model later, outside this tx.
                tagging.queueNew(id);
                record Link(long photoId, int order) {
                }
                List<Link> links = jdbc.sql("""
                                SELECT dp.photo_id, dp.display_order FROM draft_photo dp
                                JOIN photo p ON p.id = dp.photo_id
                                WHERE dp.draft_id = :d AND p.user_id = :u
                                ORDER BY dp.display_order, dp.photo_id
                                """)
                        .param("d", draftId)
                        .param("u", user.id())
                        .query((rs, n) -> new Link(rs.getLong("photo_id"), rs.getInt("display_order")))
                        .list();
                int order = 0;
                for (Link link : links) {
                    // visit_photo.photo_id is the primary key: the same photo can never be confirmed twice.
                    jdbc.sql("INSERT INTO visit_photo (photo_id, visit_id, display_order) VALUES (:p, :v, :o)")
                            .param("p", link.photoId())
                            .param("v", id)
                            .param("o", order++)
                            .update();
                }
                return id;
            });
        } catch (ConfirmLostException | DuplicateKeyException e) {
            // A concurrent request confirmed first (or the version moved on). Re-read outside the rolled-back tx.
            Optional<VisitDto> winner = visits.findBySourceDraft(user.id(), draftId);
            if (winner.isPresent()) {
                return new ConfirmResult(winner.get(), false);
            }
            if (e instanceof DuplicateKeyException) {
                throw ApiException.versionConflict("사진이 이미 다른 방문에 확정되었습니다.");
            }
            // The winner's visit may already have been deleted together with this draft.
            throw findDraft(user.id(), draftId).isEmpty() ? ApiException.notFound() : ApiException.versionConflict();
        }
        return new ConfirmResult(visits.get(user.id(), Objects.requireNonNull(visitId)), true);
    }

    // ---------------------------------------------------------------- helpers

    private VisitDto existingVisit(long userId, long draftId) {
        // Deleting a visit removes its draft too; a delete between the two reads means both are gone.
        return visits.findBySourceDraft(userId, draftId).orElseThrow(ApiException::notFound);
    }

    private ApiException conflictFor(long userId, long draftId) {
        Optional<DraftRow> latest = findDraft(userId, draftId);
        if (latest.isEmpty()) {
            return ApiException.notFound();
        }
        return latest.get().confirmed() ? ApiException.draftConfirmed() : ApiException.versionConflict();
    }

    private void requireBatch(long userId, long batchId) {
        Long count = jdbc.sql("SELECT COUNT(*) FROM upload_batch WHERE id = :id AND user_id = :u")
                .param("id", batchId)
                .param("u", userId)
                .query(Long.class)
                .single();
        if (count == null || count == 0) {
            throw ApiException.notFound();
        }
    }

    private Optional<DraftRow> findDraft(long userId, long draftId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM visit_draft WHERE id = :id AND user_id = :u")
                .param("id", draftId)
                .param("u", userId)
                .query(DraftRow::map)
                .optional();
    }

    private List<DraftRow> findDraftsOfBatch(long userId, long batchId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM visit_draft WHERE batch_id = :b AND user_id = :u ORDER BY id")
                .param("b", batchId)
                .param("u", userId)
                .query(DraftRow::map)
                .list();
    }

    private long photoCount(long draftId) {
        Long count = jdbc.sql("SELECT COUNT(*) FROM draft_photo WHERE draft_id = :d")
                .param("d", draftId)
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    private DraftDto getDto(long userId, long draftId) {
        DraftRow row = findDraft(userId, draftId).orElseThrow(ApiException::notFound);
        return toDtos(userId, List.of(row)).get(0);
    }

    private List<DraftDto> toDtos(long userId, List<DraftRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> draftIds = rows.stream().map(DraftRow::id).toList();
        Map<Long, List<PhotoDto>> photosByDraft = photos.byDraftIds(userId, draftIds);
        Map<Long, PlaceDto> placeById = places.findOwned(userId,
                rows.stream().map(DraftRow::placeId).filter(Objects::nonNull).distinct().toList());
        Map<Long, VisitDto> visitByDraft = visits.bySourceDrafts(userId, draftIds);
        Map<Long, List<PhotoMetadata>> metadataByDraft = photos.metadataByDraftIds(userId, draftIds);
        // Callers pass drafts of a single batch.
        boolean instants = !photos.hasUnknownOffset(userId, rows.get(0).batchId());
        return rows.stream()
                .map(row -> {
                    GroupingDto grouping = grouping(row, metadataByDraft.getOrDefault(row.id(), List.of()),
                            instants);
                    List<PhotoDto> draftPhotos = photosByDraft.getOrDefault(row.id(), List.of());
                    VisitDto visit = visitByDraft.get(row.id());
                    if (visit != null) {
                        // A confirmed draft shows the visit's current values, which can be edited after confirmation.
                        return new DraftDto(row.id(), row.batchId(), row.version(), row.status(), visit.localDate(),
                                visit.localTime(), visit.place(), visit.companion(), visit.note(), visit.rating(), draftPhotos,
                                visit.id(), grouping);
                    }
                    return new DraftDto(row.id(), row.batchId(), row.version(), row.status(),
                            Inputs.formatDate(row.localDate()), Inputs.formatTime(row.localTime()),
                            row.placeId() == null ? null : placeById.get(row.placeId()),
                            row.companion(), row.note(), row.rating(), draftPhotos, null, grouping);
                })
                .toList();
    }

    /** null for drafts the user created (and those from before automatic grouping). */
    private GroupingDto grouping(DraftRow row, List<PhotoMetadata> metadata, boolean instants) {
        if (row.groupKind() == VisitGrouper.Kind.MANUAL) {
            return null;
        }
        VisitGrouper.Evidence evidence = grouper.evidence(row.groupKind(), metadata, instants);
        return new GroupingDto(row.groupKind().name(), row.reviewReason(), row.gapMinutes(), row.radiusMeters(),
                PhotoDto.formatTakenAt(evidence.firstTakenAt()), PhotoDto.formatTakenAt(evidence.lastTakenAt()),
                evidence.longestGapMinutes(), evidence.radiusMeters(), row.groupEdited());
    }
}
