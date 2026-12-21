package com.visitlog.api.common;

import com.fasterxml.jackson.databind.JsonNode;

/** For record request bodies Jackson leaves an omitted property as Java null. JSON null is a NullNode. */
public final class RatingInput {

    private RatingInput() {
    }

    public static Integer parse(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 1 || value.intValue() > 5) {
            throw ApiException.validation("별점은 1~5의 정수여야 합니다.");
        }
        return value.intValue();
    }
}
