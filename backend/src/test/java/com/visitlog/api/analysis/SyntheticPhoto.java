package com.visitlog.api.analysis;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

/**
 * Builds JPEGs with real EXIF bytes, written independently of the library that reads them. Null fields are omitted.
 * Displayed upright, every image has a red band along its top edge.
 */
public record SyntheticPhoto(String dateTimeOriginal, String offset, Double latitude, Double longitude, int orientation,
                             String modifyDate) {

    private static final int ASCII = 2;
    private static final int SHORT = 3;
    private static final int LONG = 4;
    private static final int RATIONAL = 5;

    public static SyntheticPhoto of(String dateTimeOriginal, String offset, Double latitude, Double longitude) {
        return new SyntheticPhoto(dateTimeOriginal, offset, latitude, longitude, 1, null);
    }

    public SyntheticPhoto rotated(int newOrientation) {
        return new SyntheticPhoto(dateTimeOriginal, offset, latitude, longitude, newOrientation, modifyDate);
    }

    /** {@code width} x {@code height} are the stored (sensor) dimensions. */
    public byte[] jpeg(int width, int height, Color color) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, width, height);
        g.setColor(Color.RED);
        int band = Math.min(width, height) / 5;
        switch (orientation) { // The stored edge that ends up on top when displayed.
            case 3, 4 -> g.fillRect(0, height - band, width, band);
            case 5, 6 -> g.fillRect(0, 0, band, height);
            case 7, 8 -> g.fillRect(width - band, 0, band, height);
            default -> g.fillRect(0, 0, width, band);
        }
        g.dispose();
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "jpg", encoded);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return withExif(encoded.toByteArray(), tiff());
    }

    /** Inserts an APP1 segment right after the JFIF APP0. */
    static byte[] withExif(byte[] jpeg, byte[] tiff) {
        int insertAt = 4 + (((jpeg[4] & 0xFF) << 8) | (jpeg[5] & 0xFF));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, insertAt);
        out.writeBytes(ByteBuffer.allocate(4).putShort((short) 0xFFE1).putShort((short) (tiff.length + 8)).array());
        out.writeBytes(new byte[] {'E', 'x', 'i', 'f', 0, 0});
        out.writeBytes(tiff);
        out.write(jpeg, insertAt, jpeg.length - insertAt);
        return out.toByteArray();
    }

    private record Entry(int tag, int type, int count, byte[] value) {
    }

    private byte[] tiff() {
        List<Entry> exif = new ArrayList<>();
        if (dateTimeOriginal != null) {
            exif.add(ascii(0x9003, dateTimeOriginal));
        }
        if (offset != null) {
            exif.add(ascii(0x9011, offset));
        }
        List<Entry> gps = new ArrayList<>();
        if (latitude != null && longitude != null) {
            gps.add(ascii(1, latitude < 0 ? "S" : "N"));
            gps.add(degrees(2, latitude));
            gps.add(ascii(3, longitude < 0 ? "W" : "E"));
            gps.add(degrees(4, longitude));
        }

        // The pointers have a fixed size, so IFD0 can be laid out first with placeholders.
        int exifAt = 8 + ifd(ifd0(0, 0), 8).length;
        byte[] exifBytes = ifd(exif, exifAt);
        int gpsAt = exifAt + exifBytes.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {'M', 'M', 0, 42, 0, 0, 0, 8});
        out.writeBytes(ifd(ifd0(exifAt, gpsAt), 8));
        out.writeBytes(exifBytes);
        out.writeBytes(ifd(gps, gpsAt));
        return out.toByteArray();
    }

    private List<Entry> ifd0(int exifAt, int gpsAt) {
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry(0x0112, SHORT, 1, ByteBuffer.allocate(4).putShort((short) orientation).array()));
        if (modifyDate != null) {
            entries.add(ascii(0x0132, modifyDate));
        }
        entries.add(new Entry(0x8769, LONG, 1, ByteBuffer.allocate(4).putInt(exifAt).array()));
        entries.add(new Entry(0x8825, LONG, 1, ByteBuffer.allocate(4).putInt(gpsAt).array()));
        return entries;
    }

    private static Entry ascii(int tag, String text) {
        byte[] value = (text + "\0").getBytes(StandardCharsets.US_ASCII);
        return new Entry(tag, ASCII, value.length, value);
    }

    private static Entry degrees(int tag, double signed) {
        double value = Math.abs(signed);
        int degrees = (int) value;
        int minutes = (int) ((value - degrees) * 60);
        long seconds = Math.round((value - degrees - minutes / 60d) * 3600 * 10_000);
        return new Entry(tag, RATIONAL, 3, ByteBuffer.allocate(24).putInt(degrees).putInt(1).putInt(minutes).putInt(1)
                .putInt((int) seconds).putInt(10_000).array());
    }

    private static byte[] ifd(List<Entry> entries, int at) {
        int dataAt = at + 2 + entries.size() * 12 + 4;
        ByteBuffer table = ByteBuffer.allocate(dataAt - at);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        table.putShort((short) entries.size());
        for (Entry entry : entries) {
            table.putShort((short) entry.tag()).putShort((short) entry.type()).putInt(entry.count());
            if (entry.value().length <= 4) {
                table.put(entry.value()).put(new byte[4 - entry.value().length]);
            } else {
                table.putInt(dataAt + data.size());
                data.writeBytes(entry.value());
            }
        }
        table.putInt(0);
        return ByteBuffer.allocate(table.capacity() + data.size()).put(table.array()).put(data.toByteArray()).array();
    }
}
