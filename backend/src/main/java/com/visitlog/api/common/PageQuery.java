package com.visitlog.api.common;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

public record PageQuery(boolean newest, int limit) {

    public static PageQuery parse(String order, String limit) {
        boolean newest = switch (order == null ? "newest" : order) {
            case "newest" -> true;
            case "oldest" -> false;
            default -> throw ApiException.validation("order는 newest 또는 oldest여야 합니다.");
        };
        if (limit == null) {
            return new PageQuery(newest, 20);
        }
        if (!limit.matches("[1-9][0-9]?") || Integer.parseInt(limit) > 50) {
            throw ApiException.validation("limit은 1~50의 정수여야 합니다.");
        }
        return new PageQuery(newest, Integer.parseInt(limit));
    }

    public String direction() {
        return newest ? " DESC" : " ASC";
    }

    public String comparison() {
        return newest ? " < " : " > ";
    }

    public String key(String cursor, String scope) {
        if (cursor == null) {
            return null;
        }
        String prefix = scope + "|" + newest + "|";
        try {
            if (cursor.length() > 300 || !cursor.matches("[A-Za-z0-9_-]+")) {
                throw invalidCursor();
            }
            String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            if (!decoded.startsWith(prefix) || decoded.length() == prefix.length()) {
                throw invalidCursor();
            }
            return decoded.substring(prefix.length());
        } catch (IllegalArgumentException e) {
            throw invalidCursor();
        }
    }

    public String cursor(String scope, String key) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
                (scope + "|" + newest + "|" + key).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Cursor scope part for a search text: a short digest, so long queries keep cursors under the length limit.
     * {@code "-"} when there is no search.
     */
    public static String queryScope(String query) {
        if (query == null) {
            return "-";
        }
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(query.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest, 0, 8);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Lower-cased {@code %text%} pattern for {@code LIKE ... ESCAPE '!'}. */
    public static String likePattern(String text) {
        String escaped = text.toLowerCase(java.util.Locale.ROOT)
                .replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }

    public static ApiException invalidCursor() {
        return ApiException.validation("cursor가 현재 조회 조건과 맞지 않습니다.");
    }

    public record Page<T>(List<T> items, String nextCursor) {
    }
}
