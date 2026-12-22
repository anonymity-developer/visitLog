package com.visitlog.api.visit;

import java.util.List;

import com.visitlog.api.place.PlaceDto;

public record MapPinDto(PlaceDto place, int visitCount, List<MapPinVisitDto> visits) {

    public record MapPinVisitDto(long id, String localDate, String localTime, String coverThumbnailUrl,
                                 Integer rating) {
    }
}
