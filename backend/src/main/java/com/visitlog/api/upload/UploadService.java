package com.visitlog.api.upload;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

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
import com.visitlog.api.upload.UploadDtos.RejectedFile;
import com.visitlog.api.upload.UploadDtos.UploadResponse;
import com.visitlog.api.upload.UploadDtos.UploadResult;

/**
 * Validates and stores images, then records the batch, photos and pending job in one transaction.
 * File writes happen outside the transaction and are removed if the DB write fails.
 */
@Service
public class UploadService {

    public static final int MAX_FILES = 20;
    public static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    public static final long MAX_REQUEST_BYTES = 60L * 1024 * 1024;
    private static final int KEY_MAX = 100;
    private static final int FILE_NAME_MAX = 255;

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

    private record StoredFile(AcceptedFile file, String storageKey, String thumbnailKey) {
    }

    public UploadResult upload(CurrentUser user, String idempotencyKey, List<MultipartFile> files, boolean imageAnalysis) {
        String key = idempotencyKey == null ? null : idempotencyKey.trim();
        if (key == null || key.isEmpty() || key.length() > KEY_MAX) {
            throw ApiException.validation("Idempotency-Key 헤더(1~100자)가 필요합니다.");
        }
        if (files == null || files.isEmpty()) {
            throw ApiException.validation("photos 파일이 1개 이상 필요합니다.");
        }
        if (files.size() > MAX_FILES) {
            throw ApiException.validation("한 번에 최대 " + MAX_FILES + "장까지 올릴 수 있습니다.");
        }

        List<byte[]> contents = readAll(files);
        String requestHash = requestHash(contents);

        Optional<BatchRow> existing = findBatch(user.id(), key);
        if (existing.isPresent()) {
            return replay(user.id(), existing.get(), requestHash, imageAnalysis);
        }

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

        List<StoredFile> stored = new ArrayList<>();
        try {
            for (AcceptedFile file : accepted) {
                stored.add(store(user.id(), file, contents.get(file.index())));
            }
            UploadResponse response = tx.execute(status -> persist(user.id(), key, requestHash, stored, rejected, imageAnalysis));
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
        List<PhotoDto> acceptedPhotos = new ArrayList<>();
        int order = 0;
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
        jobs.enqueueFirst(batchId);
        return new UploadResponse(batchId, acceptedPhotos, rejected, List.of());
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
        List<byte[]> contents = new ArrayList<>(files.size());
        long total = 0;
        for (MultipartFile file : files) {
            if (file.getSize() > MAX_FILE_BYTES) {
                throw ApiException.payloadTooLarge("파일 하나는 10MB를 넘을 수 없습니다.");
            }
            total += file.getSize();
            if (total > MAX_REQUEST_BYTES) {
                throw ApiException.payloadTooLarge("요청 전체는 60MB를 넘을 수 없습니다.");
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
