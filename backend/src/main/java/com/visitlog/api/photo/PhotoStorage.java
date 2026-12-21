package com.visitlog.api.photo;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Private local storage under {@code visitlog.storage.dir}. Keys are "{userId}/{random}.{ext}";
 * the original file name is never used on disk or in logs.
 */
@Component
public class PhotoStorage {

    private static final Logger log = LoggerFactory.getLogger(PhotoStorage.class);

    private final Path root;

    public PhotoStorage(@Value("${visitlog.storage.dir}") String dir) {
        this.root = Path.of(dir).toAbsolutePath().normalize();
    }

    /** Absolute, normalized storage root. */
    public Path root() {
        return root;
    }

    /** Absolute path for a key; rejects keys that would escape the root. */
    public Path pathOf(String key) {
        return resolve(key);
    }

    public String write(long userId, String objectName, byte[] data) {
        String key = userId + "/" + objectName;
        Path target = resolve(key);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, data, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to store photo object", e);
        }
        return key;
    }

    public Optional<byte[]> read(String key) {
        Path path = resolve(key);
        if (!Files.isRegularFile(path)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readAllBytes(path));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read photo object", e);
        }
    }

    public boolean exists(String key) {
        return Files.isRegularFile(resolve(key));
    }

    public void deleteQuietly(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException | RuntimeException e) {
            // Orphans are removed by a later cleanup job; the key itself is not sensitive but stays out of logs.
            log.warn("Failed to delete a stored photo object during rollback");
        }
    }

    private Path resolve(String key) {
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root)) {
            throw new IllegalArgumentException("Invalid storage key");
        }
        return path;
    }
}
