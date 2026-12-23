package com.visitlog.api.visit;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.visitlog.api.ai.VisitTagging;
import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.photo.PhotoStorage;
import com.visitlog.api.upload.UploadService;
import com.visitlog.api.upload.UploadService.StoredFile;

/**
 * Replaces the photos of a confirmed visit: keeps, drops, adds and reorders them in one transaction.
 *
 * <p>New photos join the visit's own upload batch and are also linked to its confirmed source draft, so a later
 * re-analysis of that batch sees them as assigned and never proposes them again. They are not analysed: the visit's
 * date, time and place stay what the user confirmed. Dropped photos lose their rows and files, like a deleted
 * visit's. The first photo is the cover.
 */
@Service
public class VisitPhotoService {

    public static final int MAX_PHOTOS = UploadService.MAX_FILES;
    private static final String NEW_PREFIX = "new:";

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final UploadService uploads;
    private final PhotoStorage storage;
    private final VisitTagging tagging;
    private final VisitService visits;

    public VisitPhotoService(JdbcClient jdbc, PlatformTransactionManager transactionManager, UploadService uploads,
                             PhotoStorage storage, VisitTagging tagging, VisitService visits) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.uploads = uploads;
        this.storage = storage;
        this.tagging = tagging;
        this.visits = visits;
    }

    /** One entry of the requested order: an existing photo id, or the index of a new file. */
    private record Slot(Long photoId, Integer newIndex) {
    }

    /**
     * @param order every photo the visit should have, first one is the cover: an existing photo id ({@code "12"})
     *              or a new file by its position in {@code files} ({@code "new:0"})
     */
    public VisitDto replace(CurrentUser user, long visitId, Integer version, List<String> order,
                            List<MultipartFile> files) {
        if (version == null) {
            throw ApiException.validation("version이 필요합니다.");
        }
        List<MultipartFile> newFiles = files == null ? List.of() : files.stream().filter(f -> !f.isEmpty()).toList();
        List<Slot> slots = parseOrder(order, newFiles.size());
        // Fail fast before any file is written; the transaction checks again under the lock.
        int current = jdbc.sql("SELECT version FROM visit WHERE id = :id AND user_id = :u")
                .param("id", visitId).param("u", user.id()).query(Integer.class).optional()
                .orElseThrow(ApiException::notFound);
        if (current != version) {
            throw ApiException.versionConflict();
        }

        List<StoredFile> stored = newFiles.isEmpty() ? List.of() : uploads.storeAll(user.id(), newFiles);
        List<String> removedKeys;
        try {
            removedKeys = tx.execute(status -> apply(user.id(), visitId, version, slots, stored));
        } catch (Throwable e) {
            uploads.discardStored(stored);
            throw e;
        }
        Objects.requireNonNull(removedKeys).forEach(storage::deleteQuietly);
        return visits.get(user.id(), visitId);
    }

    private List<String> apply(long userId, long visitId, int version, List<Slot> slots, List<StoredFile> stored) {
        Long sourceDraftId = jdbc.sql("SELECT source_draft_id FROM visit WHERE id = :id AND user_id = :u FOR UPDATE")
                .param("id", visitId).param("u", userId).query(Long.class).optional()
                .orElseThrow(ApiException::notFound);
        long batchId = jdbc.sql("SELECT batch_id FROM visit_draft WHERE id = :d AND user_id = :u")
                .param("d", sourceDraftId).param("u", userId).query(Long.class).single();
        // Same lock order as deleting a visit: visit, then its batch (shared with analysis publication).
        jdbc.sql("SELECT id FROM upload_batch WHERE id = :b AND user_id = :u FOR UPDATE")
                .param("b", batchId).param("u", userId).query(Long.class).single();

        int updated = jdbc.sql("UPDATE visit SET version = version + 1 WHERE id = :id AND user_id = :u AND version = :v")
                .param("id", visitId).param("u", userId).param("v", version).update();
        if (updated == 0) {
            throw ApiException.versionConflict();
        }

        List<Long> before = jdbc.sql("""
                        SELECT vp.photo_id FROM visit_photo vp JOIN photo p ON p.id = vp.photo_id
                        WHERE vp.visit_id = :v AND p.user_id = :u
                        ORDER BY vp.display_order, vp.photo_id
                        """)
                .param("v", visitId).param("u", userId).query(Long.class).list();
        Set<Long> kept = new HashSet<>();
        for (Slot slot : slots) {
            if (slot.photoId() != null) {
                if (!before.contains(slot.photoId())) {
                    throw ApiException.validation("이 기록에 없는 사진이 들어 있습니다.");
                }
                kept.add(slot.photoId());
            }
        }
        List<Long> removed = before.stream().filter(id -> !kept.contains(id)).toList();

        List<Long> added = uploads.insertIntoBatch(userId, batchId, stored);
        List<Long> after = new ArrayList<>(slots.size());
        for (Slot slot : slots) {
            after.add(slot.photoId() != null ? slot.photoId() : added.get(slot.newIndex()));
        }

        List<String> removedKeys = List.of();
        if (!removed.isEmpty()) {
            record Keys(String storageKey, String thumbnailKey) {
            }
            removedKeys = jdbc.sql("SELECT storage_key, thumbnail_key FROM photo WHERE id IN (:ids) AND user_id = :u")
                    .param("ids", removed).param("u", userId)
                    .query((rs, n) -> new Keys(rs.getString(1), rs.getString(2))).list().stream()
                    .flatMap(k -> Stream.of(k.storageKey(), k.thumbnailKey())).toList();
            jdbc.sql("DELETE FROM visit_photo WHERE visit_id = :v AND photo_id IN (:ids)")
                    .param("v", visitId).param("ids", removed).update();
            jdbc.sql("DELETE FROM draft_photo WHERE photo_id IN (:ids)").param("ids", removed).update();
            jdbc.sql("DELETE FROM photo WHERE id IN (:ids) AND user_id = :u")
                    .param("ids", removed).param("u", userId).update();
            // A pending re-analysis proposal may name a photo that no longer exists.
            jdbc.sql("""
                    UPDATE analysis_job SET proposal = NULL, proposed_drafts = 0
                    WHERE batch_id = :b AND proposal IS NOT NULL
                    """).param("b", batchId).update();
        }

        // visit_photo.photo_id is unique, so the remaining rows are rewritten in the new order.
        jdbc.sql("DELETE FROM visit_photo WHERE visit_id = :v").param("v", visitId).update();
        int nextDraftOrder = jdbc.sql("""
                SELECT COALESCE(MAX(display_order), -1) + 1 FROM draft_photo WHERE draft_id = :d
                """).param("d", sourceDraftId).query(Integer.class).single();
        for (int i = 0; i < after.size(); i++) {
            jdbc.sql("INSERT INTO visit_photo (photo_id, visit_id, display_order) VALUES (:p, :v, :o)")
                    .param("p", after.get(i)).param("v", visitId).param("o", i).update();
        }
        for (Long photoId : added) {
            jdbc.sql("INSERT INTO draft_photo (photo_id, draft_id, display_order) VALUES (:p, :d, :o)")
                    .param("p", photoId).param("d", sourceDraftId).param("o", nextDraftOrder++).update();
        }

        // The search index reads the first photos' thumbnails; index again whenever the list or its order changes.
        if (!after.equals(before)) {
            tagging.reset(visitId, VisitTagging.QUEUED);
        }
        return removedKeys;
    }

    private static List<Slot> parseOrder(List<String> order, int newCount) {
        if (order == null || order.isEmpty()) {
            throw ApiException.validation("기록에는 사진이 1장 이상 있어야 합니다.");
        }
        if (order.size() > MAX_PHOTOS) {
            throw ApiException.validation("기록 하나에 사진은 최대 " + MAX_PHOTOS + "장입니다.");
        }
        List<Slot> slots = new ArrayList<>(order.size());
        Set<Long> seenIds = new HashSet<>();
        Set<Integer> seenNew = new HashSet<>();
        for (String raw : order) {
            String item = raw == null ? "" : raw.trim();
            try {
                if (item.startsWith(NEW_PREFIX)) {
                    int index = Integer.parseInt(item.substring(NEW_PREFIX.length()));
                    if (index < 0 || index >= newCount || !seenNew.add(index)) {
                        throw ApiException.validation("order의 새 사진 번호가 올바르지 않습니다: " + item);
                    }
                    slots.add(new Slot(null, index));
                } else {
                    long id = Long.parseLong(item);
                    if (!seenIds.add(id)) {
                        throw ApiException.validation("order에 같은 사진이 두 번 있습니다: " + item);
                    }
                    slots.add(new Slot(id, null));
                }
            } catch (NumberFormatException e) {
                throw ApiException.validation("order 항목은 사진 id 또는 new:번호입니다: " + item);
            }
        }
        if (seenNew.size() != newCount) {
            throw ApiException.validation("올린 새 사진은 모두 order에 넣어야 합니다.");
        }
        return slots;
    }
}
