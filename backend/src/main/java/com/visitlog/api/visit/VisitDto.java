package com.visitlog.api.visit;

import java.util.List;

import com.visitlog.api.photo.PhotoDto;
import com.visitlog.api.place.PlaceDto;

/** {@code localDate} is null when the visit date is unknown. */
public record VisitDto(long id, int version, String localDate, String localTime, PlaceDto place, String companion, String note, Integer rating,
                       List<PhotoDto> photos, long sourceDraftId) {
}
