package com.visitlog.api.upload;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import com.visitlog.api.analysis.AnalysisJobs;
import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.common.Db;
import com.visitlog.api.common.Inputs;
import com.visitlog.api.photo.PhotoDto;
import com.visitlog.api.photo.PhotoQueries;
import com.visitlog.api.photo.PhotoStorage;
import com.visitlog.api.upload.UploadDtos.BatchDto;
import com.visitlog.api.upload.UploadDtos.OpenBatchDto;
import com.visitlog.api.upload.UploadDtos.RejectedFile;
import com.visitlog.api.upload.UploadDtos.UploadResponse;
import com.visitlog.api.upload.UploadDtos.UploadResult;

/**
 * Validates and stores images, then records the batch, photos and pending job in one transaction.
 * File writes happen outside the transaction and are removed if the DB write fails.
 */
@Service
public class UploadService {

    public static final int MAX_FILES = 10;
    public static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    public static final long MAX_REQUEST_BYTES = 100L * 1024 * 1024;
    private static final int KEY_MAX = 100;
    private static final int FILE_NAME_MAX = 255;
    private static final int OPEN_LIST_MAX = 50;
    private static final int OPEN_LIST_THUMBNAILS = 4;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ImageInspector inspector;
    private final PhotoStorage storage;
    private final PhotoQueries photos;
    private final AnalysisJobs jobs;

    public UploadService(JdbcClient jdbc, PlatformTransactionManager transactionManager, ImageInspector inspector,
                         PhotoStorage storage, PhotoQueries photos, AnalysisJobs jobs) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.inspector = inspector;
        this.storage = storage;
        this.photos = photos;
        this.jobs = jobs;
    }

    private record BatchRow(long id, String requestHash, boolean imageAnalysis) {
    }

    private record AcceptedFile(int index, String fileName, long size, ImageInspector.Inspected image) {
    }

    /** An inspected image already written to storage, waiting for its {@code photo} row. */
    public record StoredFile(AcceptedFile file, String storageKey, String thumbnailKey) {
    }

    private record Validation(List<AcceptedFile> accepted, List<RejectedFile> rejected) {
    }

    public UploadResult upload(CurrentUser user, String idempotencyKey, List<MultipartFile> files, boolean imageAnalysis) {
        String key = idempotencyKey == null ? null : idempotencyKey.trim();
        if (key == null || key.isEmpty() || key.length() > KEY_MAX) {
            throw ApiException.validation("Idempotency-Key 헤더(1~100자)가 필요합니다.");
        }
        List<byte[]> contents = readAll(files);
        String requestHash = requestHash(contents);

        Optional<BatchRow> existing = findBatch(user.id(), key);
        if (existing.isPresent()) {
            return replay(user.id(), existing.get(), requestHash, imageAnalysis);
        }

        Validation validation = inspect(files, contents);
        List<StoredFile> stored = new ArrayList<>();
        try {
            for (AcceptedFile file : validation.accepted()) {
                stored.add(store(user.id(), file, contents.get(file.index())));
            }
            UploadResponse response = tx.execute(status -> persist(user.id(), key, requestHash, stored,
                    validation.rejected(), imageAnalysis));
            return new UploadResult(response, true);
        } catch (DuplicateKeyException e) {
            // A concurrent request with the same key won the race; answer as a replay of that batch.
            deleteQuietly(stored);
            BatchRow winner = findBatch(user.id(), key).orElseThrow(() -> e);
            return replay(user.id(), winner, requestHash, imageAnalysis);
        } catch (Throwable e) {
            // Includes Errors such as OutOfMemoryError: written files are removed, then the original is rethrown.
            deleteQuietly(stored);
            throw e;
        }
    }

    /**
     * Reads, inspects and writes every file to storage for a caller that inserts the rows itself in its own
     * transaction (photos added to a confirmed visit). Unlike an upload, one unreadable file rejects the whole
     * request: the user picked these exact photos for one record. On any failure nothing stays in storage.
     */
    public List<StoredFile> storeAll(long userId, List<MultipartFile> files) {
        List<byte[]> contents = readAll(files);
        Validation validation = inspect(files, contents);
        if (!validation.rejected().isEmpty()) {
            throw ApiException.validation("사진으로 읽을 수 없는 파일이 있습니다.", validation.rejected());
        }
        List<StoredFile> stored = new ArrayList<>();
        try {
            for (AcceptedFile file : validation.accepted()) {
                stored.add(store(userId, file, contents.get(file.index())));
            }
            return stored;
        } catch (Throwable e) {
            deleteQuietly(stored);
            throw e;
        }
    }

    /** Removes files from {@link #storeAll} whose rows were never committed. */
    public void discardStored(List<StoredFile> stored) {
        deleteQuietly(stored);
    }

    /**
     * Inserts photo rows for stored files at the end of the batch's upload order and returns their ids in the
     * same order. Call inside a transaction that already holds the batch row lock.
     */
    public List<Long> insertIntoBatch(long userId, long batchId, List<StoredFile> stored) {
        int nextOrder = jdbc.sql("""
                SELECT COALESCE(MAX(upload_order), -1) + 1 FROM photo WHERE batch_id = :b AND user_id = :u
                """).param("b", batchId).param("u", userId).query(Integer.class).single();
        return insertPhotos(userId, batchId, stored, nextOrder, Inputs.nowUtc()).stream().map(PhotoDto::id).toList();
    }

    public List<PhotoDto> listPhotos(CurrentUser user, long batchId) {
        getBatch(user, batchId);
        return photos.byBatch(user.id(), batchId);
    }

    public UploadResponse appendPhotos(CurrentUser user, long batchId, List<MultipartFile> files) {
        getBatch(user, batchId);
        List<byte[]> contents = readAll(files);
        Validation validation = inspect(files, contents);
        List<StoredFile> stored = new ArrayList<>();
        try {
            for (AcceptedFile file : validation.accepted()) {
                stored.add(store(user.id(), file, contents.get(file.index())));
            }
            return tx.execute(status -> {
                // The revision check locks the batch until the new photos and job commit together.
                jobs.enqueueNext(user.id(), batchId);
                record PhotoLimits(int count, long bytes, int nextOrder) {
                }
                PhotoLimits existing = jdbc.sql("""
                        SELECT COUNT(*), COALESCE(SUM(size_bytes), 0), COALESCE(MAX(upload_order), -1) + 1
                        FROM photo WHERE batch_id = :b AND user_id = :u
                        """).param("b", batchId).param("u", user.id())
                        .query((rs, row) -> new PhotoLimits(rs.getInt(1), rs.getLong(2), rs.getInt(3))).single();
                if (existing.count() + stored.size() > MAX_FILES) {
                    throw ApiException.validation("한 업로드에 최대 " + MAX_FILES + "장까지 보관할 수 있습니다.");
                }
                if (existing.bytes() + validation.accepted().stream().mapToLong(AcceptedFile::size).sum()
                        > MAX_REQUEST_BYTES) {
                    throw ApiException.payloadTooLarge("한 업로드의 사진 전체는 100MB를 넘을 수 없습니다.");
                }
                List<PhotoDto> accepted = insertPhotos(user.id(), batchId, stored, existing.nextOrder(), Inputs.nowUtc());
                jdbc.sql("UPDATE upload_batch SET image_hints_paused = TRUE WHERE id = :b AND user_id = :u")
                        .param("b", batchId).param("u", user.id()).update();
                clearProposals(batchId);
                return new UploadResponse(batchId, accepted, validation.rejected(), List.of());
            });
        } catch (Throwable e) {
            deleteQuietly(stored);
            throw e;
        }
    }

    public void deletePhoto(CurrentUser user, long batchId, long photoId) {
        record Removal(String storageKey, String thumbnailKey, Long draftId, int version, String draftStatus) {
        }
        Removal removed = tx.execute(status -> {
            jobs.lockIdleBatch(user.id(), batchId);
            Removal photo = jdbc.sql("""
                    SELECT p.storage_key, p.thumbnail_key, d.id, d.version, d.status
                    FROM photo p LEFT JOIN draft_photo dp ON dp.photo_id = p.id
                    LEFT JOIN visit_draft d ON d.id = dp.draft_id AND d.user_id = p.user_id AND d.batch_id = p.batch_id
                    WHERE p.id = :p AND p.batch_id = :b AND p.user_id = :u
                    """).param("p", photoId).param("b", batchId).param("u", user.id())
                    .query((rs, row) -> new Removal(rs.getString(1), rs.getString(2), rs.getObject(3, Long.class),
                            rs.getInt(4), rs.getString(5))).optional().orElseThrow(ApiException::notFound);
            if (photo.draftId() != null) {
                if (!"OPEN".equals(photo.draftStatus())) {
                    throw ApiException.draftConfirmed();
                }
                int updated = jdbc.sql("""
                        UPDATE visit_draft SET version = version + 1, group_edited = TRUE, updated_at = :now
                        WHERE id = :d AND user_id = :u AND status = 'OPEN' AND version = :v
                        """).param("now", Inputs.nowUtc()).param("d", photo.draftId())
                        .param("u", user.id()).param("v", photo.version()).update();
                if (updated == 0) {
                    throw ApiException.versionConflict();
                }
                jdbc.sql("DELETE FROM draft_photo WHERE photo_id = :p AND draft_id = :d")
                        .param("p", photoId).param("d", photo.draftId()).update();
            }
            jdbc.sql("DELETE FROM photo WHERE id = :p AND batch_id = :b AND user_id = :u")
                    .param("p", photoId).param("b", batchId).param("u", user.id()).update();
            if (photo.draftId() != null) {
                // Removing the last photo leaves nothing to confirm, so the draft goes with it.
                jdbc.sql("""
                        DELETE FROM visit_draft
                        WHERE id = :d AND user_id = :u AND status = 'OPEN'
                          AND NOT EXISTS (SELECT 1 FROM draft_photo dp WHERE dp.draft_id = :d)
                        """).param("d", photo.draftId()).param("u", user.id()).update();
            }
            clearProposals(batchId);
            return photo;
        });
        storage.deleteQuietly(removed.storageKey());
        storage.deleteQuietly(removed.thumbnailKey());
    }

    /**
     * Uploads that still need the user, newest first: analysis in progress, or photos that are not part of a
     * confirmed visit yet. Fully confirmed or emptied uploads drop out on their own.
     */
    public List<OpenBatchDto> listOpen(CurrentUser user) {
        record Row(long id, String status, String createdAt, int photos, int pending, Integer processed,
                   int openDrafts) {
        }
        List<Row> rows = jdbc.sql("""
                SELECT * FROM (
                    SELECT b.id, b.created_at, COALESCE(j.status, b.status) AS analysis_status, j.processed_photos,
                           (SELECT COUNT(*) FROM photo p WHERE p.batch_id = b.id AND p.user_id = b.user_id) AS photos,
                           (SELECT COUNT(*) FROM photo p WHERE p.batch_id = b.id AND p.user_id = b.user_id
                                AND NOT EXISTS (SELECT 1 FROM visit_photo vp WHERE vp.photo_id = p.id)) AS pending,
                           (SELECT COUNT(*) FROM visit_draft d WHERE d.batch_id = b.id AND d.user_id = b.user_id
                                AND d.status = 'OPEN') AS open_drafts
                    FROM upload_batch b LEFT JOIN analysis_job j ON j.batch_id = b.id AND j.revision = b.analysis_revision
                    WHERE b.user_id = :u
                ) t
                WHERE t.analysis_status IN ('QUEUED', 'RUNNING', 'RETRY_WAIT') OR t.pending > 0
                ORDER BY t.created_at DESC, t.id DESC
                LIMIT :limit
                """).param("u", user.id()).param("limit", OPEN_LIST_MAX)
                .query((rs, n) -> new Row(rs.getLong("id"), rs.getString("analysis_status"),
                        Inputs.formatUtc(rs.getObject("created_at", LocalDateTime.class)), rs.getInt("photos"),
                        rs.getInt("pending"), rs.getObject("processed_photos", Integer.class), rs.getInt("open_drafts")))
                .list();
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, List<String>> thumbnails = new HashMap<>();
        jdbc.sql("""
                SELECT p.batch_id, p.id FROM photo p
                WHERE p.user_id = :u AND p.batch_id IN (:ids)
                  AND NOT EXISTS (SELECT 1 FROM visit_photo vp WHERE vp.photo_id = p.id)
                ORDER BY p.batch_id, p.upload_order, p.id
                """).param("u", user.id()).param("ids", rows.stream().map(Row::id).toList())
                .query((rs, n) -> Map.entry(rs.getLong(1), rs.getLong(2)))
                .list()
                .forEach(entry -> {
                    List<String> urls = thumbnails.computeIfAbsent(entry.getKey(), id -> new ArrayList<>());
                    if (urls.size() < OPEN_LIST_THUMBNAILS) {
                        urls.add(PhotoDto.thumbnailUrl(entry.getValue()));
                    }
                });
        return rows.stream().map(row -> new OpenBatchDto(row.id(), row.status(), row.createdAt(), row.photos(),
                row.pending(), row.processed() == null ? row.photos() : row.processed(), row.openDrafts(),
                thumbnails.getOrDefault(row.id(), List.of()))).toList();
    }

    /**
     * Throws away what the user has not confirmed: open drafts and photos outside a confirmed visit.
     * Confirmed visits and their photos stay, and so does the batch row. Refused while analysis runs.
     */
    public void discard(CurrentUser user, long batchId) {
        List<String> keys = tx.execute(status -> {
            jobs.lockIdleBatch(user.id(), batchId);
            // Locking the open drafts makes a concurrent confirm wait, then find its draft gone.
            List<Long> openDrafts = jdbc.sql("""
                    SELECT id FROM visit_draft WHERE batch_id = :b AND user_id = :u AND status = 'OPEN' FOR UPDATE
                    """).param("b", batchId).param("u", user.id()).query(Long.class).list();
            if (!openDrafts.isEmpty()) {
                jdbc.sql("DELETE FROM draft_photo WHERE draft_id IN (:ids)").param("ids", openDrafts).update();
                jdbc.sql("DELETE FROM visit_draft WHERE id IN (:ids) AND user_id = :u AND status = 'OPEN'")
                        .param("ids", openDrafts).param("u", user.id()).update();
            }
            record Stored(long id, String storageKey, String thumbnailKey) {
            }
            List<Stored> stored = jdbc.sql("""
                    SELECT p.id, p.storage_key, p.thumbnail_key FROM photo p
                    WHERE p.batch_id = :b AND p.user_id = :u
                      AND NOT EXISTS (SELECT 1 FROM visit_photo vp WHERE vp.photo_id = p.id)
                      AND NOT EXISTS (SELECT 1 FROM draft_photo dp WHERE dp.photo_id = p.id)
                    """).param("b", batchId).param("u", user.id())
                    .query((rs, n) -> new Stored(rs.getLong(1), rs.getString(2), rs.getString(3))).list();
            if (!stored.isEmpty()) {
                jdbc.sql("DELETE FROM photo WHERE id IN (:ids) AND user_id = :u")
                        .param("ids", stored.stream().map(Stored::id).toList()).param("u", user.id()).update();
            }
            clearProposals(batchId);
            return stored.stream().flatMap(photo -> Stream.of(photo.storageKey(), photo.thumbnailKey())).toList();
        });
        Objects.requireNonNull(keys).forEach(storage::deleteQuietly);
    }

    private void clearProposals(long batchId) {
        jdbc.sql("""
                UPDATE analysis_job SET proposal = NULL, proposed_drafts = 0
                WHERE batch_id = :b AND proposal IS NOT NULL
                """).param("b", batchId).update();
    }

    private Validation inspect(List<MultipartFile> files, List<byte[]> contents) {
        List<AcceptedFile> accepted = new ArrayList<>();
        List<RejectedFile> rejected = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            String fileName = safeFileName(files.get(i).getOriginalFilename(), i);
            try {
                ImageInspector.Inspected image = inspector.inspect(contents.get(i));
                accepted.add(new AcceptedFile(i, fileName, contents.get(i).length, image));
            } catch (ImageInspector.RejectedImageException e) {
                rejected.add(new RejectedFile(i, fileName, e.code(), e.getMessage()));
            }
        }
        if (accepted.isEmpty()) {
            throw ApiException.validation("접수할 수 있는 이미지가 없습니다.", rejected);
        }
        return new Validation(accepted, rejected);
    }

    public BatchDto getBatch(CurrentUser user, long batchId) {
        return jdbc.sql("""
                SELECT b.id, b.created_at, b.analysis_revision, b.status AS batch_status,
                       COALESCE(j.status, b.status) AS analysis_status,
                       COALESCE(j.attempts, 0) AS attempts, j.processed_photos,
                       COALESCE(j.proposed_drafts, 0) AS proposed_drafts,
                       (SELECT COUNT(*) FROM photo p WHERE p.batch_id = b.id AND p.user_id = b.user_id) AS photos,
                       (SELECT COUNT(*) FROM visit_draft d WHERE d.batch_id = b.id AND d.user_id = b.user_id) AS drafts,
                       (SELECT COUNT(*) FROM visit_draft d WHERE d.batch_id = b.id AND d.user_id = b.user_id
                            AND d.status = 'OPEN') AS open_drafts
                FROM upload_batch b LEFT JOIN analysis_job j ON j.batch_id = b.id AND j.revision = b.analysis_revision
                WHERE b.id = :b AND b.user_id = :u
                """).param("b", batchId).param("u", user.id())
                .query((rs, row) -> new BatchDto(rs.getLong("id"), rs.getString("analysis_status"),
                        rs.getInt("photos"), rs.getInt("drafts"), rs.getInt("open_drafts"),
                        Inputs.formatUtc(rs.getObject("created_at", LocalDateTime.class)),
                        rs.getInt("analysis_revision"), rs.getInt("attempts"),
                        rs.getObject("processed_photos") == null ? rs.getInt("photos") : rs.getInt("processed_photos"),
                        rs.getString("batch_status").equals("READY"), rs.getInt("proposed_drafts")))
                .optional().orElseThrow(ApiException::notFound);
    }

    public BatchDto requestAnalysis(CurrentUser user, long batchId) {
        jobs.enqueueNext(user.id(), batchId);
        return getBatch(user, batchId);
    }

    private UploadResponse persist(long userId, String key, String requestHash, List<StoredFile> stored,
                                  List<RejectedFile> rejected, boolean imageAnalysis) {
        LocalDateTime now = Inputs.nowUtc();
        long batchId = Db.insert(jdbc.sql("""
                        INSERT INTO upload_batch (user_id, idempotency_key, request_hash, status, created_at, image_analysis)
                        VALUES (:u, :k, :h, :s, :now, :image)
                        """)
                .param("u", userId)
                .param("k", key)
                .param("h", requestHash)
                .param("s", "QUEUED")
                .param("now", now)
                .param("image", imageAnalysis));
        List<PhotoDto> acceptedPhotos = insertPhotos(userId, batchId, stored, 0, now);
        jobs.enqueueFirst(batchId);
        return new UploadResponse(batchId, acceptedPhotos, rejected, List.of());
    }

    private List<PhotoDto> insertPhotos(long userId, long batchId, List<StoredFile> stored, int startOrder,
                                        LocalDateTime now) {
        List<PhotoDto> acceptedPhotos = new ArrayList<>();
        int order = startOrder;
        for (StoredFile file : stored) {
            ImageInspector.Inspected image = file.file().image();
            long photoId = Db.insert(jdbc.sql("""
                            INSERT INTO photo (user_id, batch_id, storage_key, thumbnail_key, original_name, mime_type,
                                               size_bytes, width, height, upload_order, created_at)
                            VALUES (:u, :b, :sk, :tk, :name, :mime, :size, :w, :h, :ord, :now)
                            """)
                    .param("u", userId)
                    .param("b", batchId)
                    .param("sk", file.storageKey())
                    .param("tk", file.thumbnailKey())
                    .param("name", file.file().fileName())
                    .param("mime", image.mimeType())
                    .param("size", file.file().size())
                    .param("w", image.width())
                    .param("h", image.height())
                    .param("ord", order)
                    .param("now", now));
            acceptedPhotos.add(PhotoDto.of(photoId, file.file().fileName(), image.width(), image.height(),
                    null, null, false));
            order++;
        }
        return acceptedPhotos;
    }

    /** Same key: identical files replay the batch (200), anything else is 409. */
    private UploadResult replay(long userId, BatchRow batch, String requestHash, boolean imageAnalysis) {
        if (!batch.requestHash().equals(requestHash) || batch.imageAnalysis() != imageAnalysis) {
            throw ApiException.idempotencyConflict();
        }
        List<PhotoDto> accepted = photos.byBatch(userId, batch.id());
        List<Long> draftIds = jdbc.sql("SELECT id FROM visit_draft WHERE batch_id = :b AND user_id = :u ORDER BY id")
                .param("b", batch.id())
                .param("u", userId)
                .query(Long.class)
                .list();
        // Rejected files are not persisted, so a replay reports none.
        return new UploadResult(new UploadResponse(batch.id(), accepted, List.of(), draftIds), false);
    }

    private Optional<BatchRow> findBatch(long userId, String key) {
        return jdbc.sql("SELECT id, request_hash, image_analysis FROM upload_batch WHERE user_id = :u AND idempotency_key = :k")
                .param("u", userId)
                .param("k", key)
                .query((rs, n) -> new BatchRow(rs.getLong("id"), rs.getString("request_hash"), rs.getBoolean("image_analysis")))
                .optional();
    }

    private StoredFile store(long userId, AcceptedFile file, byte[] original) {
        String objectId = UUID.randomUUID().toString();
        String storageKey = storage.write(userId, objectId + "." + file.image().extension(), original);
        try {
            String thumbnailKey = storage.write(userId, objectId + "_thumb.jpg", file.image().thumbnailJpeg());
            return new StoredFile(file, storageKey, thumbnailKey);
        } catch (Throwable e) {
            storage.deleteQuietly(storageKey);
            throw e;
        }
    }

    private void deleteQuietly(List<StoredFile> stored) {
        for (StoredFile file : stored) {
            storage.deleteQuietly(file.storageKey());
            storage.deleteQuietly(file.thumbnailKey());
        }
    }

    private static List<byte[]> readAll(List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            throw ApiException.validation("photos 파일이 1개 이상 필요합니다.");
        }
        if (files.size() > MAX_FILES) {
            throw ApiException.validation("한 번에 최대 " + MAX_FILES + "장까지 올릴 수 있습니다.");
        }
        List<byte[]> contents = new ArrayList<>(files.size());
        long total = 0;
        for (MultipartFile file : files) {
            if (file.getSize() > MAX_FILE_BYTES) {
                throw ApiException.payloadTooLarge("파일 하나는 10MB를 넘을 수 없습니다.");
            }
            total += file.getSize();
            if (total > MAX_REQUEST_BYTES) {
                throw ApiException.payloadTooLarge("요청 전체는 100MB를 넘을 수 없습니다.");
            }
            try {
                contents.add(file.getBytes());
            } catch (IOException e) {
                throw new UncheckedIOException("Failed to read an uploaded part", e);
            }
        }
        return contents;
    }

    /** SHA-256 over the concatenated SHA-256 digests of each file, in request order. */
    static String requestHash(List<byte[]> contents) {
        try {
            MessageDigest outer = MessageDigest.getInstance("SHA-256");
            for (byte[] content : contents) {
                outer.update(MessageDigest.getInstance("SHA-256").digest(content));
            }
            return HexFormat.of().formatHex(outer.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Keeps only the last path segment, drops control characters and caps the length. */
    static String safeFileName(String original, int index) {
        String name = original == null ? "" : original;
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) {
            name = "photo-" + (index + 1);
        }
        if (name.length() > FILE_NAME_MAX) {
            name = name.substring(0, FILE_NAME_MAX);
        }
        return name;
    }
}
