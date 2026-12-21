package com.visitlog.api.photo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Removes stored files no photo row refers to: uploads interrupted before the DB commit and files
 * that could not be removed when their visit was deleted. Uploads write files before the commit, so
 * only files older than the grace period are considered.
 */
@Component
public class OrphanPhotoCleanup {

    private static final Logger log = LoggerFactory.getLogger(OrphanPhotoCleanup.class);
    private static final Pattern USER_DIR = Pattern.compile("[1-9]\\d{0,17}");
    /** Only names UploadService generates; anything else under the root is left alone. */
    private static final Pattern STORED_NAME = Pattern.compile(
            "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}(\\.jpg|\\.png|_thumb\\.jpg)");

    private final JdbcClient jdbc;
    private final PhotoStorage storage;
    private final boolean enabled;
    private final Duration grace;

    public OrphanPhotoCleanup(JdbcClient jdbc, PhotoStorage storage,
                              @Value("${visitlog.storage.cleanup.enabled}") boolean enabled,
                              @Value("${visitlog.storage.cleanup.grace}") Duration grace) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.enabled = enabled;
        this.grace = grace;
    }

    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "${visitlog.storage.cleanup.interval}")
    void scheduled() {
        if (enabled) {
            cleanUp(Instant.now());
        }
    }

    /** Returns the number of files removed. */
    public int cleanUp(Instant now) {
        Instant cutoff = now.minus(grace);
        int removed = 0;
        int failed = 0;
        for (Path userDir : list(storage.root())) {
            String user = userDir.getFileName().toString();
            if (!USER_DIR.matcher(user).matches() || !Files.isDirectory(userDir, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            // List files first, then read the keys: a photo committed in between is already in the key set.
            List<Path> candidates = list(userDir).stream().filter(file -> isOldStoredFile(file, cutoff)).toList();
            if (candidates.isEmpty()) {
                continue;
            }
            Set<String> referenced = referencedKeys(user);
            List<Path> orphans = candidates.stream()
                    .filter(file -> !referenced.contains(user + "/" + file.getFileName()))
                    .toList();
            if (orphans.isEmpty()) {
                continue;
            }
            if (photoTableIsEmpty()) {
                log.warn("Skipped orphan photo cleanup: files exist but the photo table is empty. "
                        + "Check that the database and storage directory belong together.");
                return removed;
            }
            for (Path orphan : orphans) {
                try {
                    if (Files.deleteIfExists(orphan)) {
                        removed++;
                    }
                } catch (IOException e) {
                    failed++;
                }
            }
        }
        if (removed > 0 || failed > 0) {
            log.info("Orphan photo cleanup removed {} files, {} failed", removed, failed);
        }
        return removed;
    }

    private static boolean isOldStoredFile(Path file, Instant cutoff) {
        try {
            return STORED_NAME.matcher(file.getFileName().toString()).matches()
                    && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    && Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff);
        } catch (IOException e) {
            return false; // Removed or unreadable meanwhile; the next run looks again.
        }
    }

    private Set<String> referencedKeys(String user) {
        Set<String> keys = new HashSet<>();
        jdbc.sql("SELECT storage_key, thumbnail_key FROM photo WHERE user_id = :u")
                .param("u", Long.parseLong(user))
                .query(rs -> {
                    keys.add(rs.getString("storage_key"));
                    keys.add(rs.getString("thumbnail_key"));
                });
        return keys;
    }

    private boolean photoTableIsEmpty() {
        return jdbc.sql("SELECT id FROM photo LIMIT 1").query(Long.class).optional().isEmpty();
    }

    private static List<Path> list(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.list(dir)) {
            return paths.toList();
        } catch (IOException e) {
            log.warn("Failed to list a photo storage directory during orphan cleanup");
            return List.of();
        }
    }
}
