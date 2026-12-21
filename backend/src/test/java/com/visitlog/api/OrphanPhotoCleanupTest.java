package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.visitlog.api.photo.OrphanPhotoCleanup;
import com.visitlog.api.photo.PhotoStorage;

class OrphanPhotoCleanupTest extends ApiTestSupport {

    @Autowired
    OrphanPhotoCleanup cleanup;
    @Autowired
    PhotoStorage storage;

    Instant now;

    @BeforeEach
    void emptyStorage() throws IOException {
        now = Instant.now();
        if (Files.exists(storage.root())) {
            try (Stream<Path> paths = Files.walk(storage.root())) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }

    @Test
    void removesOnlyOldUnreferencedStoredFiles() throws Exception {
        upload(USER_A, "kept", jpegs("k-", 1));
        List<String> referenced = jdbc.sql("SELECT storage_key, thumbnail_key FROM photo")
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2))).single();
        for (String key : referenced) {
            age(key, Duration.ofDays(30));
        }
        String orphan = write(USER_A, UUID.randomUUID() + ".jpg", Duration.ofHours(25));
        String orphanThumb = write(USER_A, UUID.randomUUID() + "_thumb.jpg", Duration.ofHours(25));
        // A user without any photo row left still gets cleaned up.
        String otherUser = write(USER_B, UUID.randomUUID() + ".png", Duration.ofHours(25));
        String inProgress = write(USER_A, UUID.randomUUID() + ".jpg", Duration.ofHours(23));
        String foreignName = write(USER_A, "notes.jpg", Duration.ofDays(30));

        assertThat(cleanup.cleanUp(now)).isEqualTo(3);

        assertThat(List.of(orphan, orphanThumb, otherUser)).noneMatch(storage::exists);
        assertThat(referenced).allMatch(storage::exists);
        assertThat(List.of(inProgress, foreignName)).allMatch(storage::exists);
        assertThat(cleanup.cleanUp(now)).isZero();
    }

    @Test
    void doesNothingWhenThePhotoTableIsEmpty() throws Exception {
        String file = write(USER_A, UUID.randomUUID() + ".jpg", Duration.ofDays(30));
        assertThat(cleanup.cleanUp(now)).isZero();
        assertThat(storage.exists(file)).isTrue();
    }

    @Test
    void toleratesAMissingStorageDirectory() {
        assertThat(Files.exists(storage.root())).isFalse();
        assertThat(cleanup.cleanUp(now)).isZero();
    }

    private String write(long userId, String name, Duration age) throws IOException {
        String key = storage.write(userId, name, new byte[] {1});
        age(key, age);
        return key;
    }

    private void age(String key, Duration age) throws IOException {
        Files.setLastModifiedTime(storage.pathOf(key), FileTime.from(now.minus(age)));
    }
}
