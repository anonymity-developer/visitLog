package com.visitlog.api.upload;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.event.IIOReadWarningListener;
import javax.imageio.stream.ImageInputStream;

import org.springframework.stereotype.Component;

import com.visitlog.api.analysis.ExifExtractor;

/**
 * Decides the image format from the file signature (not the extension or Content-Type),
 * decodes it to verify integrity and produces an upright, re-encoded JPEG
 * thumbnail without metadata.
 */
@Component
public class ImageInspector {

    public static final int THUMBNAIL_LONG_SIDE = 480;
    /** Decompression-bomb guard: 40 megapixels, checked against the header before any pixel is decoded. */
    static final long MAX_PIXELS = 40_000_000L;

    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] RIFF_MAGIC = {'R', 'I', 'F', 'F'};
    private static final byte[] WEBP_MAGIC = {'W', 'E', 'B', 'P'};

    private final ExifExtractor exif;

    public ImageInspector(ExifExtractor exif) {
        this.exif = exif;
    }

    /** {@code width}/{@code height} are the displayed dimensions, after applying the EXIF orientation. */
    public record Inspected(String mimeType, String extension, int width, int height, byte[] thumbnailJpeg) {
    }

    public static final class RejectedImageException extends Exception {
        private final String code;

        RejectedImageException(String code, String message) {
            super(message, null, false, false);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    public Inspected inspect(byte[] data) throws RejectedImageException {
        if (data == null || data.length == 0) {
            throw new RejectedImageException("EMPTY_FILE", "빈 파일입니다.");
        }
        String format;
        String mimeType;
        String extension;
        if (startsWith(data, JPEG_MAGIC)) {
            format = "jpeg";
            mimeType = "image/jpeg";
            extension = "jpg";
        } else if (startsWith(data, PNG_MAGIC)) {
            format = "png";
            mimeType = "image/png";
            extension = "png";
        } else if (isWebp(data)) {
            format = "webp";
            mimeType = "image/webp";
            extension = "webp";
        } else {
            throw new RejectedImageException("UNSUPPORTED_TYPE", "JPEG, PNG 또는 WebP 이미지가 아닙니다.");
        }

        Decoded decoded = decode(data, format);
        int orientation = "png".equals(format) ? 1 : exif.readOrientation(data);
        byte[] thumbnail = thumbnail(decoded.image(), orientation);
        boolean swap = orientation >= 5;
        return new Inspected(mimeType, extension, swap ? decoded.height() : decoded.width(),
                swap ? decoded.width() : decoded.height(), thumbnail);
    }

    /** {@code width}/{@code height} are the original header dimensions; {@code image} may be subsampled. */
    private record Decoded(int width, int height, BufferedImage image) {
    }

    /** Largest integer step that keeps the decoded long side at or above the thumbnail size. */
    static int subsampling(int width, int height) {
        return Math.max(1, Math.max(width, height) / THUMBNAIL_LONG_SIDE);
    }

    private static Decoded decode(byte[] data, String format) throws RejectedImageException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(format);
            if (input == null || !readers.hasNext()) {
                throw decodeFailed();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                // Header-only read: oversized images are rejected before any pixel buffer is allocated.
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > MAX_PIXELS) {
                    throw new RejectedImageException("DECODE_FAILED", "처리할 수 없는 이미지 크기입니다.");
                }
                // Decode only every n-th pixel so memory scales with the thumbnail, not the original.
                ImageReadParam param = reader.getDefaultReadParam();
                int step = subsampling(width, height);
                param.setSourceSubsampling(step, step, 0, 0);

                // Truncated or corrupt data is reported by the JDK decoders as warnings; treat them as broken.
                // TODO(phase 2): with real camera/phone samples, decide which warnings other than truncation
                //  (e.g. missing EOI) are harmless and could be accepted instead of rejected.
                AtomicBoolean warned = new AtomicBoolean(false);
                IIOReadWarningListener listener = (source, warning) -> warned.set(true);
                reader.addIIOReadWarningListener(listener);
                BufferedImage image = reader.read(0, param);
                if (image == null || warned.get()) {
                    throw decodeFailed();
                }
                return new Decoded(width, height, image);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            throw decodeFailed();
        }
    }

    private static byte[] thumbnail(BufferedImage source, int orientation) throws RejectedImageException {
        int width = source.getWidth();
        int height = source.getHeight();
        int longSide = Math.max(width, height);
        double scale = longSide > THUMBNAIL_LONG_SIDE ? (double) THUMBNAIL_LONG_SIDE / longSide : 1.0;
        int targetWidth = Math.max(1, (int) Math.round(width * scale));
        int targetHeight = Math.max(1, (int) Math.round(height * scale));

        boolean swap = orientation >= 5;
        BufferedImage target = new BufferedImage(swap ? targetHeight : targetWidth, swap ? targetWidth : targetHeight,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = target.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, target.getWidth(), target.getHeight());
            g.transform(upright(orientation, targetWidth, targetHeight));
            g.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            // A fresh raster written by ImageIO carries no EXIF (and therefore no GPS) metadata.
            if (!ImageIO.write(target, "jpg", out)) {
                throw decodeFailed();
            }
        } catch (IOException e) {
            throw decodeFailed();
        }
        return out.toByteArray();
    }

    /** Maps stored pixels of a {@code w} x {@code h} image to their displayed position for EXIF orientation 1..8. */
    private static AffineTransform upright(int orientation, int w, int h) {
        return switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0); // mirrored
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h); // 180 degrees
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h); // mirrored, 180 degrees
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0); // transposed
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0); // 90 degrees clockwise
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w); // transversed
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, w); // 90 degrees counterclockwise
            default -> new AffineTransform();
        };
    }

    private static RejectedImageException decodeFailed() {
        return new RejectedImageException("DECODE_FAILED", "이미지를 읽을 수 없습니다.");
    }

    /** RIFF container whose form type (bytes 8..11) is WEBP. */
    public static boolean isWebp(byte[] data) {
        return startsWith(data, RIFF_MAGIC) && startsWith(data, 8, WEBP_MAGIC);
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        return startsWith(data, 0, prefix);
    }

    private static boolean startsWith(byte[] data, int offset, byte[] prefix) {
        if (data.length < offset + prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (data[offset + i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
