package com.visitlog.api.analysis;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Capture facts read from a photo. Missing or unusable values are null; coordinates are either both set or both null.
 *
 * @param takenAt     local wall-clock time of capture, never converted
 * @param offset      UTC offset of {@code takenAt}, null when the camera did not record it
 * @param orientation EXIF orientation 1..8, 1 when missing
 */
public record PhotoMetadata(LocalDateTime takenAt, ZoneOffset offset, Double latitude, Double longitude,
                            int orientation) {

    public static final PhotoMetadata NONE = new PhotoMetadata(null, null, null, null, 1);

    public boolean hasGps() {
        return latitude != null && longitude != null;
    }

    /** True when the displayed image has width and height swapped compared to the stored pixels. */
    public boolean swapsSides() {
        return orientation >= 5;
    }
}
