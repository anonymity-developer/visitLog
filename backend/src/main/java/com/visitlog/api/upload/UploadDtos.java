package com.visitlog.api.upload;

import java.util.List;

import com.visitlog.api.photo.PhotoDto;

public final class UploadDtos {

    private UploadDtos() {
    }

    public record RejectedFile(int index, String fileName, String code, String message) {
    }

    public record UploadResponse(long batchId, List<PhotoDto> accepted, List<RejectedFile> rejected,
                                 List<Long> draftIds) {
    }

    public record BatchDto(long batchId, String status, int photoCount, int draftCount, int openDraftCount,
                           String createdAt, int revision, int attempts, int processedPhotoCount,
                           boolean editable, int proposedDraftCount) {
    }

    /**
     * An upload that still needs the user: analysis running, or photos not yet confirmed into a visit.
     * {@code pendingPhotoCount} counts those unconfirmed photos; {@code thumbnailUrls} shows up to four of them.
     */
    public record OpenBatchDto(long batchId, String status, String createdAt, int photoCount, int pendingPhotoCount,
                               int processedPhotoCount, int openDraftCount, List<String> thumbnailUrls) {
    }

    /** {@code created} is false for an idempotent replay (HTTP 200 instead of 202). */
    public record UploadResult(UploadResponse response, boolean created) {
    }
}
