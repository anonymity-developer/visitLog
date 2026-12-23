package com.visitlog.api.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/** Parsing and formatting helpers for user-entered local dates and times (no time zone conversion). */
public final class Inputs {

    public static final int COMPANION_MAX = 100;
    public static final int NOTE_MAX = 1000;

    private static final Pattern TIME = Pattern.compile("^([01]\\d|2[0-3]):([0-5]\\d)$");

    private Inputs() {
    }

    public static LocalDate parseDate(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(raw.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException e) {
            throw ApiException.validation(field + "는 YYYY-MM-DD 형식이어야 합니다.");
        }
    }

    public static LocalTime parseTime(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        var matcher = TIME.matcher(raw.trim());
        if (!matcher.matches()) {
            throw ApiException.validation(field + "는 HH:mm 형식이어야 합니다.");
        }
        return LocalTime.of(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)));
    }

    public static String formatDate(LocalDate date) {
        return date == null ? null : date.toString();
    }

    public static String formatTime(LocalTime time) {
        return time == null ? null : String.format("%02d:%02d", time.getHour(), time.getMinute());
    }

    /** Trims; blank becomes null; longer than {@code max} characters is a validation error. */
    public static String optionalText(String raw, int max, String field) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > max) {
            throw ApiException.validation(field + "는 " + max + "자 이하여야 합니다.");
        }
        return trimmed;
    }

    /**
     * Current UTC time cut to microseconds, the precision of {@code DATETIME(6)}. Without the cut the database rounds
     * the stored value up, so a row written "now" can look slightly in the future to a query made in the same clock
     * tick (Windows clocks advance in coarse steps) and is not due yet.
     */
    public static LocalDateTime nowUtc() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }

    public static String formatUtc(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC).toString();
    }
}
