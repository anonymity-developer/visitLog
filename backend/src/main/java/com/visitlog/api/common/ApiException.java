package com.visitlog.api.common;

import java.util.List;

import org.springframework.http.HttpStatus;

/**
 * Domain error mapped to the contract error body {code, message, details?}.
 * Messages must never contain coordinates, file names, companions or notes.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final List<?> details;

    public ApiException(HttpStatus status, String code, String message, List<?> details) {
        super(message, null, false, false);
        this.status = status;
        this.code = code;
        this.details = details;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<?> details() {
        return details;
    }

    public static ApiException csrfRejected() {
        return new ApiException(HttpStatus.FORBIDDEN, "CSRF_REJECTED", "앱에서 보낸 요청이 아닙니다.", null);
    }

    public static ApiException unauthorized() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증된 사용자가 아닙니다.", null);
    }

    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "리소스를 찾을 수 없습니다.", null);
    }

    public static ApiException validation(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", message, null);
    }

    public static ApiException validation(String message, List<?> details) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION", message, details);
    }

    public static ApiException payloadTooLarge(String message) {
        return new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", message, null);
    }

    public static ApiException versionConflict() {
        return versionConflict("다른 곳에서 먼저 수정되었습니다. 새로 불러온 뒤 다시 시도하세요.");
    }

    public static ApiException versionConflict(String message) {
        return new ApiException(HttpStatus.CONFLICT, "VERSION_CONFLICT", message, null);
    }

    public static ApiException idempotencyConflict() {
        return new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
                "같은 Idempotency-Key로 다른 요청이 이미 접수되었습니다.", null);
    }

    public static ApiException draftConfirmed() {
        return new ApiException(HttpStatus.CONFLICT, "DRAFT_CONFIRMED", "이미 확정된 초안은 수정할 수 없습니다.", null);
    }

    public static ApiException aiDisabled() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_DISABLED", "AI 기능이 꺼져 있습니다.", null);
    }

    public static ApiException aiRateLimited() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_RATE_LIMITED",
                "AI 요청이 너무 많습니다. 잠시 후 다시 시도하세요.", null);
    }

    public static ApiException aiUnavailable() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "AI_UNAVAILABLE",
                "AI 응답을 받지 못했습니다. 잠시 후 다시 시도하세요.", null);
    }

    public static ApiException noVisits() {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "NO_VISITS", "이 날짜에 확정한 방문이 없습니다.", null);
    }
}
