package com.visitlog.api.visit;

import java.util.List;

import com.visitlog.api.ai.VisitKeywordDto;
import com.visitlog.api.photo.PhotoDto;
import com.visitlog.api.place.PlaceDto;

/**
 * {@code localDate} is null when the visit date is unknown. {@code keywords} are in keyword-list order;
 * {@code keywordStatus} is null until the visit enters the classification queue.
 */
public record VisitDto(long id, int version, String localDate, String localTime, PlaceDto place, String companion, String note, Integer rating,
                       List<PhotoDto> photos, long sourceDraftId, List<VisitKeywordDto> keywords, String keywordStatus) {
}
