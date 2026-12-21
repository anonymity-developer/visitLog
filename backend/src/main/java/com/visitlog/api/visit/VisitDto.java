package com.visitlog.api.visit;

import java.util.List;

import com.visitlog.api.photo.PhotoDto;
import com.visitlog.api.place.PlaceDto;

public record VisitDto(long id, String localDate, String localTime, PlaceDto place, String companion, String note,
                       List<PhotoDto> photos, long sourceDraftId) {
}
