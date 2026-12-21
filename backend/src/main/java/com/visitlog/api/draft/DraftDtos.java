package com.visitlog.api.draft;

import java.util.List;

import com.visitlog.api.photo.PhotoDto;
import com.visitlog.api.place.PlaceDto;
import com.visitlog.api.visit.VisitDto;

public final class DraftDtos {

    private DraftDtos() {
    }

    public record DraftDto(long id, long batchId, int version, String status, String localDate, String localTime,
                           PlaceDto place, String companion, String note, List<PhotoDto> photos, Long visitId) {
    }

    public record MovePhotosRequest(List<Long> photoIds, Long targetDraftId, Integer targetVersion) {
    }

    public record UpdateDraftRequest(Integer version, String localDate, String localTime, Long placeId,
                                     String companion, String note) {
    }

    public record ConfirmDraftRequest(Integer version) {
    }

    /** {@code created} is true only for the first successful confirmation (HTTP 201). */
    public record ConfirmResult(VisitDto visit, boolean created) {
    }
}
