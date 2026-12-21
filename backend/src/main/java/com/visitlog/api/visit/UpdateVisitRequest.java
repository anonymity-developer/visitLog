package com.visitlog.api.visit;

/** Full replacement of the editable fields; null clears a value. */
public record UpdateVisitRequest(Integer version, String localDate, String localTime, Long placeId,
                                 String companion, String note) {
}
