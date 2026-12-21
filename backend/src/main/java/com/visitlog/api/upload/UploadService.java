package com.visitlog.api.upload;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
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

import com.visitlog.api.analysis.PhotoMetadata;
import com.visitlog.api.analysis.VisitGrouper;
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
 * Synchronous upload: validates each file, stores originals and thumbnails, then records the batch,
 * photos and the OPEN drafts proposed by {@link VisitGrouper} in one transaction.
 * File writes happen outside the transaction and are removed if the DB write fails.
 */
@Service
public class UploadService {

    public static final int MAX_FILES = 20;
    public static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    public static final long MAX_REQUEST_BYTES = 60L * 1024 * 1024;
    private static final int KEY_MAX = 100;
    private static final int FILE_NAME_MAX = 255;
    static final String STATUS_READY = "READY";

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ImageInspector inspector;
    private final PhotoStorage storage;
    private final PhotoQueries photos;
    private final VisitGrouper grouper;

    public UploadService(JdbcClient jdbc, PlatformTransactionManager transactionManager, ImageInspector inspector,
                         PhotoStorage storage, PhotoQueries photos, VisitGrouper grouper) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.inspector = inspector;
        this.storage = storage;
        this.photos = photos;
        this.grouper = grouper;
    }

    private record BatchRow(long id, String requestHash, String status, LocalDateTime createdAt) {
    }

    private record AcceptedFile(int index, String fileName, long size, ImageInspector.Inspected image) {
    }

    private record StoredFile(AcceptedFile file, String storageKey, String thumbnailKey) {
    }

    private record SavedPhoto(long id, PhotoMetadata metadata) {
    }

    public UploadResult upload(CurrentUser user, String idempotencyKey, List<MultipartFile> files) {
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
            return replay(user.id(), existing.get(), requestHash);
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
            UploadResponse response = tx.execute(status -> persist(user.id(), key, requestHash, stored, rejected));
            return new UploadResult(response, true);
        } catch (DuplicateKeyException e) {
            // A concurrent request with the same key won the race; answer as a replay of that batch.
            deleteQuietly(stored);
            BatchRow winner = findBatch(user.id(), key).orElseThrow(() -> e);
            return replay(user.id(), winner, requestHash);
        } catch (Throwable e) {
            // Includes Errors such as OutOfMemoryError: written files are removed, then the original is rethrown.
            deleteQuietly(stored);
            throw e;
        }
    }

    public BatchDto getBatch(CurrentUser user, long batchId) {
        BatchRow batch = jdbc.sql("SELECT id, request_hash, status, created_at FROM upload_batch WHERE id = :id AND user_id = :u")
                .param("id", batchId)
                .param("u", user.id())
                .query((rs, n) -> new BatchRow(rs.getLong("id"), rs.getString("request_hash"),
                        rs.getString("status"), rs.getObject("created_at", LocalDateTime.class)))
                .optional()
                .orElseThrow(ApiException::notFound);
        int photoCount = count("SELECT COUNT(*) FROM photo WHERE batch_id = :b AND user_id = :u", batchId, user.id());
        int draftCount = count("SELECT COUNT(*) FROM visit_draft WHERE batch_id = :b AND user_id = :u", batchId, user.id());
        int openCount = count("SELECT COUNT(*) FROM visit_draft WHERE batch_id = :b AND user_id = :u AND status = 'OPEN'",
                batchId, user.id());
        return new BatchDto(batch.id(), batch.status(), photoCount, draftCount, openCount,
                Inputs.formatUtc(batch.createdAt()));
    }

    private UploadResponse persist(long userId, String key, String requestHash, List<StoredFile> stored,
                                  List<RejectedFile> rejected) {
        LocalDateTime now = Inputs.nowUtc();
        long batchId = Db.insert(jdbc.sql("""
                        INSERT INTO upload_batch (user_id, idempotency_key, request_hash, status, created_at)
                        VALUES (:u, :k, :h, :s, :now)
                        """)
                .param("u", userId)
                .param("k", key)
                .param("h", requestHash)
                .param("s", STATUS_READY)
                .param("now", now));
        List<PhotoDto> acceptedPhotos = new ArrayList<>();
        List<SavedPhoto> saved = new ArrayList<>();
        int order = 0;
        for (StoredFile file : stored) {
            ImageInspector.Inspected image = file.file().image();
            PhotoMetadata metadata = image.metadata();
            String offset = formatOffset(metadata.offset());
            long photoId = Db.insert(jdbc.sql("""
                            INSERT INTO photo (user_id, batch_id, storage_key, thumbnail_key, original_name, mime_type,
                                               size_bytes, width, height, upload_order, taken_at, taken_offset,
                                               latitude, longitude, created_at)
                            VALUES (:u, :b, :sk, :tk, :name, :mime, :size, :w, :h, :ord, :taken, :offset,
                                    :lat, :lon, :now)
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
                    .param("taken", metadata.takenAt(), Types.TIMESTAMP)
                    .param("offset", offset, Types.VARCHAR)
                    .param("lat", metadata.latitude(), Types.DECIMAL)
                    .param("lon", metadata.longitude(), Types.DECIMAL)
                    .param("now", now));
            saved.add(new SavedPhoto(photoId, metadata));
            acceptedPhotos.add(PhotoDto.of(photoId, file.file().fileName(), image.width(), image.height(),
                    metadata.takenAt(), offset, metadata.hasGps()));
            order++;
        }
        List<Long> draftIds = new ArrayList<>();
        for (VisitGrouper.Group<SavedPhoto> group : grouper.group(saved, SavedPhoto::metadata)) {
            draftIds.add(insertDraft(userId, batchId, group, now));
        }
        return new UploadResponse(batchId, acceptedPhotos, rejected, draftIds);
    }

    private long insertDraft(long userId, long batchId, VisitGrouper.Group<SavedPhoto> group, LocalDateTime now) {
        long draftId = Db.insert(jdbc.sql("""
                        INSERT INTO visit_draft (user_id, batch_id, version, status, local_date, local_time, group_kind,
                                                 review_reason, group_gap_minutes, group_radius_meters,
                                                 created_at, updated_at)
                        VALUES (:u, :b, 0, 'OPEN', :date, :time, :kind, :reason, :gap, :radius, :now, :now)
                        """)
                .param("u", userId)
                .param("b", batchId)
                .param("date", group.localDate(), Types.DATE)
                .param("time", group.localTime(), Types.TIME)
                .param("kind", group.kind().name())
                .param("reason", group.reason() == null ? null : group.reason().name(), Types.VARCHAR)
                .param("gap", grouper.maxGapMinutes())
                .param("radius", grouper.maxRadiusMeters())
                .param("now", now));
        int order = 0;
        for (SavedPhoto photo : group.photos()) {
            jdbc.sql("INSERT INTO draft_photo (photo_id, draft_id, display_order) VALUES (:p, :d, :o)")
                    .param("p", photo.id())
                    .param("d", draftId)
                    .param("o", order++)
                    .update();
        }
        return draftId;
    }

    /** "+09:00" style; UTC is "+00:00" rather than "Z". */
    private static String formatOffset(ZoneOffset offset) {
        return offset == null ? null : ZoneOffset.UTC.equals(offset) ? "+00:00" : offset.getId();
    }

    /** Same key: identical files replay the batch (200), anything else is 409. */
    private UploadResult replay(long userId, BatchRow batch, String requestHash) {
        if (!batch.requestHash().equals(requestHash)) {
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
        return jdbc.sql("SELECT id, request_hash, status, created_at FROM upload_batch WHERE user_id = :u AND idempotency_key = :k")
                .param("u", userId)
                .param("k", key)
                .query((rs, n) -> new BatchRow(rs.getLong("id"), rs.getString("request_hash"),
                        rs.getString("status"), rs.getObject("created_at", LocalDateTime.class)))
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

    private int count(String sql, long batchId, long userId) {
        Long value = jdbc.sql(sql).param("b", batchId).param("u", userId).query(Long.class).single();
        return value == null ? 0 : value.intValue();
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
