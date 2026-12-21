package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import com.visitlog.api.common.Db;

/** V1/V2 apply cleanly and the unique constraints that back idempotency hold at the DB level. */
class MigrationTest extends ApiTestSupport {

    @Autowired
    Flyway flyway;

    @Test
    void appliesV1AndV2() {
        // Read history through the Flyway API so the check does not depend on how H2 cases the history table.
        List<String> versions = Arrays.stream(flyway.info().applied())
                .filter(info -> info.getState() == MigrationState.SUCCESS)
                .map(info -> info.getVersion().getVersion())
                .toList();
        assertThat(versions).containsExactly("1", "2");
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(jdbc.sql("SELECT handle FROM app_user ORDER BY id").query(String.class).list())
                .containsExactly("demo-a", "demo-b");
    }

    @Test
    void uniqueConstraintsPreventDuplicateBatchVisitAndVisitPhoto() {
        LocalDateTime now = LocalDateTime.of(2026, 1, 1, 0, 0);
        long batch = Db.insert(jdbc.sql("""
                        INSERT INTO upload_batch (user_id, idempotency_key, request_hash, status, created_at)
                        VALUES (1, 'k', :h, 'READY', :now)
                        """).param("h", "0".repeat(64)).param("now", now));
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO upload_batch (user_id, idempotency_key, request_hash, status, created_at)
                        VALUES (1, 'k', :h, 'READY', :now)
                        """).param("h", "1".repeat(64)).param("now", now).update())
                .isInstanceOf(DuplicateKeyException.class);

        long photo = Db.insert(jdbc.sql("""
                        INSERT INTO photo (user_id, batch_id, storage_key, thumbnail_key, original_name, mime_type,
                                           size_bytes, width, height, upload_order, created_at)
                        VALUES (1, :b, 's', 't', 'n.jpg', 'image/jpeg', 1, 1, 1, 0, :now)
                        """).param("b", batch).param("now", now));
        long draft = insertDraft(batch, now);
        long otherDraft = insertDraft(batch, now);

        // draft_photo: a photo belongs to at most one draft.
        jdbc.sql("INSERT INTO draft_photo (photo_id, draft_id, display_order) VALUES (:p, :d, 0)")
                .param("p", photo).param("d", draft).update();
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO draft_photo (photo_id, draft_id, display_order) VALUES (:p, :d, 0)")
                .param("p", photo).param("d", otherDraft).update())
                .isInstanceOf(DuplicateKeyException.class);

        // visit.source_draft_id: one visit per draft.
        long visit = insertVisit(draft, now);
        assertThatThrownBy(() -> insertVisit(draft, now)).isInstanceOf(DuplicateKeyException.class);

        // visit_photo.photo_id: a photo is confirmed into at most one visit.
        long otherVisit = insertVisit(otherDraft, now);
        jdbc.sql("INSERT INTO visit_photo (photo_id, visit_id, display_order) VALUES (:p, :v, 0)")
                .param("p", photo).param("v", visit).update();
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO visit_photo (photo_id, visit_id, display_order) VALUES (:p, :v, 0)")
                .param("p", photo).param("v", otherVisit).update())
                .isInstanceOf(DuplicateKeyException.class);

        // Foreign keys reject unknown users.
        assertThatThrownBy(() -> jdbc.sql("""
                        INSERT INTO upload_batch (user_id, idempotency_key, request_hash, status, created_at)
                        VALUES (999, 'z', :h, 'READY', :now)
                        """).param("h", "2".repeat(64)).param("now", now).update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private long insertDraft(long batch, LocalDateTime now) {
        return Db.insert(jdbc.sql("""
                        INSERT INTO visit_draft (user_id, batch_id, version, status, created_at, updated_at)
                        VALUES (1, :b, 0, 'OPEN', :now, :now)
                        """).param("b", batch).param("now", now));
    }

    private long insertVisit(long draft, LocalDateTime now) {
        return Db.insert(jdbc.sql("""
                        INSERT INTO visit (user_id, source_draft_id, local_date, created_at)
                        VALUES (1, :d, :date, :now)
                        """).param("d", draft).param("date", LocalDate.of(2026, 1, 1)).param("now", now));
    }
}
