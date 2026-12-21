package com.visitlog.api.photo;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Coordinates are not exposed, only whether the photo has them. {@code takenAt} is local time without conversion. */
public record PhotoDto(long id, String fileName, int width, int height, String thumbnailUrl, String takenAt,
                       String takenOffset, boolean hasGps) {

    private static final DateTimeFormatter LOCAL_SECONDS = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss");

    public static String formatTakenAt(LocalDateTime takenAt) {
        return takenAt == null ? null : takenAt.format(LOCAL_SECONDS);
    }

    public static String thumbnailUrl(long photoId) {
        return "/api/v1/photos/" + photoId + "/thumbnail";
    }

    public static PhotoDto of(long id, String fileName, int width, int height, LocalDateTime takenAt,
                              String takenOffset, boolean hasGps) {
        return new PhotoDto(id, fileName, width, height, thumbnailUrl(id), formatTakenAt(takenAt), takenOffset, hasGps);
    }
}
