package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;

import com.visitlog.api.common.Db;

/** Migrations apply cleanly to an empty and to a V2 database, and the unique constraints that back idempotency hold at the DB level. */
class MigrationTest extends ApiTestSupport {

    @Autowired
    Flyway flyway;
    @Autowired
    DataSource dataSource;

    @Test
    void appliesEveryMigrationToAnEmptyDatabase() {
        // Read history through the Flyway API so the check does not depend on how H2 cases the history table.
        List<String> versions = Arrays.stream(flyway.info().applied())
                .filter(info -> info.getState() == MigrationState.SUCCESS)
                .map(info -> info.getVersion().getVersion())
                .toList();
        assertThat(versions).startsWith("1", "2", "3", "4", "5", "6", "7", "8", "9")
                .isSortedAccordingTo(java.util.Comparator.comparingInt(Integer::parseInt));
        assertThat(flyway.info().pending()).isEmpty();
        assertThat(jdbc.sql("SELECT handle FROM app_user ORDER BY id").query(String.class).list())
                .containsExactly("demo-a", "demo-b");
    }

    @Test
    void v3KeepsVisitsConfirmedBeforeTheUpgrade() {
        var config = Flyway.configure().dataSource(dataSource).cleanDisabled(false);
        config.load().clean();
        try {
            config.target("2").load().migrate();
            LocalDateTime now = LocalDateTime.of(2026, 1, 1, 0, 0);
            long batch = Db.insert(jdbc.sql("""
                            INSERT INTO upload_batch (user_id, idempotency_key, request_hash, status, created_at)
                            VALUES (1, 'v2', :h, 'READY', :now)
                            """).param("h", "0".repeat(64)).param("now", now));
            long visit = insertVisit(insertDraft(batch, now), now);
            assertThatThrownBy(() -> jdbc.sql("UPDATE visit SET local_date = NULL").update())
                    .isInstanceOf(DataIntegrityViolationException.class);

            config.target("latest").load().migrate();

            assertThat(jdbc.sql("SELECT version FROM visit WHERE id = :id").param("id", visit)
                    .query(Integer.class).single()).isZero();
            assertThat(countRows("SELECT COUNT(*) FROM visit WHERE rating IS NULL")).isEqualTo(1);
            assertThat(jdbc.sql("SELECT local_date FROM visit WHERE id = :id").param("id", visit)
                    .query(LocalDate.class).single()).isEqualTo(LocalDate.of(2026, 1, 1));
            assertThat(jdbc.sql("UPDATE visit SET local_date = NULL").update()).isEqualTo(1);
        } finally {
            // Other test classes share this database: always leave it fully migrated.
            config.target("latest").load().migrate();
        }
    }

    @Test
    void v4KeepsExistingDraftsAsManualAndPhotosWithoutMetadata() {
        var config = Flyway.configure().dataSource(dataSource).cleanDisabled(false);
        config.load().clean();
        try {
            config.target("3").load().migrate();
            LocalDateTime now = LocalDateTime.of(2026, 1, 1, 0, 0);
            long batch = Db.insert(jdbc.sql("""
                            INSERT INTO upload_batch (user_id, idempotency_key, request_hash, status, created_at)
                            VALUES (1, 'v3', :h, 'READY', :now)
                            """).param("h", "0".repeat(64)).param("now", now));
            insertDraft(batch, now);
            jdbc.sql("UPDATE visit_draft SET local_date = '2026-01-01', version = 3").update();
            jdbc.sql("""
                            INSERT INTO photo (user_id, batch_id, storage_key, thumbnail_key, original_name, mime_type,
                                               size_bytes, width, height, upload_order, created_at)
                            VALUES (1, :b, 's', 't', 'n.jpg', 'image/jpeg', 1, 1, 1, 0, :now)
                            """).param("b", batch).param("now", now).update();

            config.target("latest").load().migrate();

            assertThat(countRows("""
                    SELECT COUNT(*) FROM visit_draft WHERE group_kind = 'MANUAL' AND review_reason IS NULL
                    AND group_edited = FALSE AND version = 3 AND local_date = '2026-01-01'
                    """)).isEqualTo(1);
            assertThat(countRows("SELECT COUNT(*) FROM photo WHERE taken_at IS NULL AND latitude IS NULL")).isEqualTo(1);
        } finally {
            // Other test classes share this database: always leave it fully migrated.
            config.target("latest").load().migrate();
        }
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

    @Test
    void v15KeepsOneTagRowPerVisitAndTagAndOneSearchDocAndQueueRowPerVisit() throws Exception {
        long visit = confirmedVisit(USER_A, "v15", 1, "2026-01-02", null, null).get("id").asLong();
        assertThat(countRows("SELECT COUNT(*) FROM visit_tagging WHERE status = 'QUEUED'")).isEqualTo(1);
        assertThat(countRows("SELECT COUNT(*) FROM information_schema.tables WHERE LOWER(table_name) = 'visit_keyword'"))
                .isZero();
        LocalDateTime now = LocalDateTime.of(2026, 1, 1, 0, 0);
        jdbc.sql("INSERT INTO visit_search_tag (visit_id, tag) VALUES (:v, '피자')").param("v", visit).update();
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO visit_search_tag (visit_id, tag) VALUES (:v, '피자')")
                .param("v", visit).update()).isInstanceOf(DuplicateKeyException.class);
        jdbc.sql("INSERT INTO visit_search_doc (visit_id, description, embedding_model, embedding, updated_at) "
                + "VALUES (:v, NULL, NULL, NULL, :now)").param("v", visit).param("now", now).update();
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO visit_search_doc (visit_id, updated_at) VALUES (:v, :now)")
                .param("v", visit).param("now", now).update()).isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO visit_tagging (visit_id, status, attempts, next_attempt_at, updated_at)
                VALUES (:v, 'QUEUED', 0, :now, :now)
                """).param("v", visit).param("now", now).update())
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> jdbc.sql("INSERT INTO visit_search_tag (visit_id, tag) VALUES (-1, '피자')")
                .update()).isInstanceOf(DataIntegrityViolationException.class);

        // Deleting the visit removes its index rows.
        deleteVisit(USER_A, visit, 0).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                .status().isNoContent());
        assertThat(countRows("SELECT COUNT(*) FROM visit_search_tag")).isZero();
        assertThat(countRows("SELECT COUNT(*) FROM visit_search_doc")).isZero();
    }
}
