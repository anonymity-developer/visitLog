package com.visitlog.api.analysis;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.drew.imaging.jpeg.JpegMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.imaging.webp.WebpMetadataReader;
import com.drew.lang.GeoLocation;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifReader;
import com.drew.metadata.exif.ExifSubIFDDirectory;
import com.drew.metadata.exif.GpsDirectory;
import com.visitlog.api.upload.ImageInspector;

/**
 * Reads capture time, UTC offset, GPS position and orientation from JPEG or WebP EXIF. Values that are missing or invalid
 * stay null: file dates, edit dates and GPS clock values are never used as a substitute. Never fails an upload.
 */
@Component
public class ExifExtractor {

    private static final DateTimeFormatter EXIF_TIME =
            DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern OFFSET = Pattern.compile("[+-]\\d{2}:\\d{2}");
    /** Anything outside is a broken value; extreme years also do not fit MySQL DATETIME. */
    private static final int MIN_YEAR = 1900;
    private static final int MAX_YEAR = 2100;

    public PhotoMetadata extract(byte[] jpeg) {
        Metadata metadata = readMetadata(jpeg);
        LocalDateTime takenAt = takenAt(metadata);
        GeoLocation location = location(metadata);
        return new PhotoMetadata(takenAt, takenAt == null ? null : offset(metadata),
                location == null ? null : round(location.getLatitude()),
                location == null ? null : round(location.getLongitude()),
                orientation(metadata));
    }

    public int readOrientation(byte[] jpeg) {
        return orientation(readMetadata(jpeg));
    }

    private static Metadata readMetadata(byte[] image) {
        try {
            if (ImageInspector.isWebp(image)) {
                return WebpMetadataReader.readMetadata(new ByteArrayInputStream(image));
            }
            return JpegMetadataReader.readMetadata(new ByteArrayInputStream(image), List.of(new ExifReader()));
        } catch (ImageProcessingException | IOException | RuntimeException e) {
            return new Metadata();
        }
    }

    private static LocalDateTime takenAt(Metadata metadata) {
        String raw = firstString(metadata, ExifSubIFDDirectory.class, ExifSubIFDDirectory.TAG_DATETIME_ORIGINAL);
        if (raw == null) {
            return null;
        }
        try {
            LocalDateTime time = LocalDateTime.parse(raw, EXIF_TIME);
            return time.getYear() < MIN_YEAR || time.getYear() > MAX_YEAR ? null : time;
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static ZoneOffset offset(Metadata metadata) {
        String raw = firstString(metadata, ExifSubIFDDirectory.class, ExifSubIFDDirectory.TAG_TIME_ZONE_ORIGINAL);
        if (raw == null || !OFFSET.matcher(raw).matches()) {
            return null;
        }
        try {
            return ZoneOffset.of(raw);
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static GeoLocation location(Metadata metadata) {
        for (GpsDirectory gps : metadata.getDirectoriesOfType(GpsDirectory.class)) {
            GeoLocation location = gps.getGeoLocation();
            // (0, 0) is what devices write without a fix. The comparisons also reject NaN.
            if (location != null && !location.isZero()
                    && Math.abs(location.getLatitude()) <= 90 && Math.abs(location.getLongitude()) <= 180) {
                return location;
            }
        }
        return null;
    }

    private static int orientation(Metadata metadata) {
        ExifIFD0Directory ifd0 = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
        Integer value = ifd0 == null ? null : ifd0.getInteger(ExifIFD0Directory.TAG_ORIENTATION);
        return value == null || value < 1 || value > 8 ? 1 : value;
    }

    private static <T extends Directory> String firstString(Metadata metadata, Class<T> type, int tag) {
        for (T directory : metadata.getDirectoriesOfType(type)) {
            String value = directory.getString(tag);
            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }
        return null;
    }

    /** Six decimals (about 0.1 m), the precision stored in the database. */
    private static double round(double degrees) {
        return Math.round(degrees * 1_000_000d) / 1_000_000d;
    }
}
