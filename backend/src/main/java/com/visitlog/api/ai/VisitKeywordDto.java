package com.visitlog.api.ai;

/** One keyword of a visit. {@code source} is {@code AI} or {@code USER}. */
public record VisitKeywordDto(String code, String source) {
}
