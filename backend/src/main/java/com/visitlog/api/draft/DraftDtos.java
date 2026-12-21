package com.visitlog.api.draft;

import java.util.List;

import com.visitlog.api.photo.PhotoDto;
import com.visitlog.api.place.PlaceDto;
import com.visitlog.api.visit.VisitDto;
import com.fasterxml.jackson.databind.JsonNode;

public final class DraftDtos {

    private DraftDtos() {
    }

    public record DraftDto(long id, long batchId, int version, String status, String localDate, String localTime,
                           PlaceDto place, String companion, String note, Integer rating, List<PhotoDto> photos, Long visitId,
                           GroupingDto grouping) {
    }

    /** Why the draft was proposed. The limits are those used when grouping; the facts describe the current photos. */
    public record GroupingDto(String kind, String reviewReason, int gapLimitMinutes, int radiusLimitMeters,
                              String firstTakenAt, String lastTakenAt, Integer longestGapMinutes, Integer radiusMeters,
                              boolean edited) {
    }

    public record MovePhotosRequest(List<Long> photoIds, Long targetDraftId, Integer targetVersion) {
    }

    public record UpdateDraftRequest(Integer version, String localDate, String localTime, Long placeId,
                                     String companion, String note, JsonNode rating) {
    }

    public record ConfirmDraftRequest(Integer version) {
    }

    /** {@code created} is true only for the first successful confirmation (HTTP 201). */
    public record ConfirmResult(VisitDto visit, boolean created) {
    }
}
