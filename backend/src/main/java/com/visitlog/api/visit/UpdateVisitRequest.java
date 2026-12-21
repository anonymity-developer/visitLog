package com.visitlog.api.visit;

import com.fasterxml.jackson.databind.JsonNode;

/** Full replacement of the editable fields. Omitted rating preserves its value. */
public record UpdateVisitRequest(Integer version, String localDate, String localTime, Long placeId,
                                 String companion, String note, JsonNode rating) {
}
