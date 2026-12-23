package com.visitlog.api.ai;

import java.sql.Types;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.visitlog.api.common.Inputs;
import com.visitlog.api.photo.PhotoStorage;

/**
 * AI search indexing queue ({@code visit_tagging}, one row per visit). The worker asks the model for hidden search
 * tags and a scene description, embeds them, and stores the result in {@code visit_search_tag} and
 * {@code visit_search_doc}. A claim sets a random
 * {@code claim_token} and pushes {@code next_attempt_at} out by a lease; every later write is guarded by that token,
 * so a worker whose lease expired (or whose row was reset by the user) cannot overwrite newer results.
 * Model calls run outside any transaction.
 */
@Component
public class VisitTagging {

    private static final Logger log = LoggerFactory.getLogger(VisitTagging.class);

    public static final String QUEUED = "QUEUED";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";
    public static final String SKIPPED = "SKIPPED";

    static final int MAX_ATTEMPTS = 3;
    static final int BACKFILL_BATCH = 20;
    static final Duration LEASE = Duration.ofMinutes(2);
    static final Duration FIRST_RETRY = Duration.ofSeconds(5);
    static final Duration SECOND_RETRY = Duration.ofSeconds(60);

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final GeminiClient gemini;
    private final PhotoStorage storage;

    public VisitTagging(JdbcClient jdbc, PlatformTransactionManager transactionManager, GeminiClient gemini,
                        PhotoStorage storage) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.gemini = gemini;
        this.storage = storage;
    }

    record Claim(long visitId, String token, int attempts) {
    }

    // ------------------------------------------------------------------ queue writes (callers own the transaction)

    /** Queues a newly confirmed visit. Call inside the confirming transaction. */
    public void queueNew(long visitId) {
        LocalDateTime now = Inputs.nowUtc();
        jdbc.sql("""
                        INSERT INTO visit_tagging (visit_id, status, attempts, next_attempt_at, claim_token, updated_at)
                        VALUES (:v, 'QUEUED', 0, :now, NULL, :now)
                        """)
                .param("v", visitId).param("now", now).update();
    }

    /**
     * Sets the row to {@code status} with zero attempts, due now, and clears the claim so an in-flight worker's
     * result is discarded. Inserts the row for visits that had none.
     */
    public void reset(long visitId, String status) {
        LocalDateTime now = Inputs.nowUtc();
        String update = """
                UPDATE visit_tagging SET status = :s, attempts = 0, next_attempt_at = :now, claim_token = NULL,
                    updated_at = :now
                WHERE visit_id = :v
                """;
        if (jdbc.sql(update).param("s", status).param("now", now).param("v", visitId).update() > 0) {
            return;
        }
        try {
            jdbc.sql("""
                            INSERT INTO visit_tagging (visit_id, status, attempts, next_attempt_at, claim_token, updated_at)
                            VALUES (:v, :s, 0, :now, NULL, :now)
                            """)
                    .param("v", visitId).param("s", status).param("now", now).update();
        } catch (DuplicateKeyException e) {
            // The worker's backfill inserted the row concurrently.
            jdbc.sql(update).param("s", status).param("now", now).param("v", visitId).update();
        }
    }

    // ------------------------------------------------------------------ worker

    /**
     * One worker tick: backfill rows for visits that have none, then index at most one due visit.
     * Does nothing while AI is unavailable, so rows stay QUEUED. Returns whether a visit was claimed.
     */
    public boolean runOnce() {
        if (!gemini.available()) {
            return false;
        }
        backfill();
        Optional<Claim> claim = claim();
        claim.ifPresent(this::process);
        return claim.isPresent();
    }

    private void backfill() {
        List<Long> missing = jdbc.sql("""
                        SELECT v.id FROM visit v LEFT JOIN visit_tagging t ON t.visit_id = v.id
                        WHERE t.visit_id IS NULL ORDER BY v.id LIMIT :limit
                        """)
                .param("limit", BACKFILL_BATCH).query(Long.class).list();
        for (Long visitId : missing) {
            try {
                queueNew(visitId);
            } catch (DuplicateKeyException e) {
                // Queued by a confirmation or another worker in the meantime.
            } catch (org.springframework.dao.DataIntegrityViolationException e) {
                // The visit was deleted in the meantime.
            }
        }
    }

    Optional<Claim> claim() {
        LocalDateTime now = Inputs.nowUtc();
        record Due(long visitId, int attempts) {
        }
        List<Due> due = jdbc.sql("""
                        SELECT visit_id, attempts FROM visit_tagging
                        WHERE status = 'QUEUED' AND next_attempt_at <= :now
                        ORDER BY next_attempt_at, visit_id LIMIT 5
                        """)
                .param("now", now)
                .query((rs, n) -> new Due(rs.getLong("visit_id"), rs.getInt("attempts")))
                .list();
        for (Due candidate : due) {
            String token = UUID.randomUUID().toString();
            int updated = jdbc.sql("""
                            UPDATE visit_tagging SET claim_token = :token, next_attempt_at = :lease, updated_at = :now
                            WHERE visit_id = :v AND status = 'QUEUED' AND next_attempt_at <= :now AND attempts = :a
                            """)
                    .param("token", token).param("lease", now.plus(LEASE)).param("now", now)
                    .param("v", candidate.visitId()).param("a", candidate.attempts()).update();
            if (updated == 1) {
                return Optional.of(new Claim(candidate.visitId(), token, candidate.attempts()));
            }
        }
        return Optional.empty();
    }

    void process(Claim claim) {
        try {
            record Target(long userId, String placeName, String note) {
            }
            Optional<Target> target = jdbc.sql("""
                            SELECT v.user_id, p.name, v.note FROM visit v
                            LEFT JOIN place p ON p.id = v.place_id AND p.user_id = v.user_id
                            WHERE v.id = :v
                            """)
                    .param("v", claim.visitId())
                    .query((rs, n) -> new Target(rs.getLong(1), rs.getString(2), rs.getString(3)))
                    .optional();
            if (target.isEmpty()) {
                return; // Deleted; the queue row went with it.
            }
            String placeName = blankToNull(target.get().placeName());
            String note = blankToNull(target.get().note());
            List<byte[]> thumbnails = thumbnails(target.get().userId(), claim.visitId());
            if (thumbnails.isEmpty() && placeName == null && note == null) {
                finish(claim, SKIPPED, null, null);
                return;
            }
            GeminiClient.VisitIndex index = gemini.indexVisit(thumbnails, placeName, note);
            finish(claim, DONE, index, embedding(claim.visitId(), placeName, index));
        } catch (AiUnavailableException | RuntimeException e) {
            log.warn("Search indexing failed for visit {} ({})", claim.visitId(), e.getClass().getSimpleName());
            fail(claim);
        }
    }

    /**
     * Vector of the visit's search document, or null when embeddings are off or the call failed. Tags are useful on
     * their own, so an embedding failure does not fail the visit; it is embedded again on its next indexing.
     */
    private float[] embedding(long visitId, String placeName, GeminiClient.VisitIndex index) {
        if (!gemini.embeddingAvailable()) {
            return null;
        }
        String document = document(placeName, index);
        if (document.isBlank()) {
            return null;
        }
        try {
            return gemini.embed(document, false);
        } catch (AiUnavailableException e) {
            log.warn("Embedding failed for visit {}", visitId);
            return null;
        }
    }

    /** Text that represents the visit for vector search. Companion names and the raw note are not included. */
    static String document(String placeName, GeminiClient.VisitIndex index) {
        StringBuilder text = new StringBuilder();
        if (placeName != null) {
            text.append("장소: ").append(placeName).append('\n');
        }
        if (!index.tags().isEmpty()) {
            text.append("태그: ").append(String.join(", ", index.tags())).append('\n');
        }
        if (!index.description().isBlank()) {
            text.append("설명: ").append(index.description());
        }
        return text.toString().strip();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private List<byte[]> thumbnails(long userId, long visitId) {
        List<String> keys = jdbc.sql("""
                        SELECT p.thumbnail_key FROM visit_photo vp
                        JOIN photo p ON p.id = vp.photo_id AND p.user_id = :u
                        WHERE vp.visit_id = :v AND p.thumbnail_key IS NOT NULL
                        ORDER BY vp.display_order, p.id
                        """)
                .param("u", userId).param("v", visitId).query(String.class).list();
        List<byte[]> result = new ArrayList<>();
        for (String key : keys) {
            if (result.size() == GeminiClient.MAX_IMAGES) {
                break;
            }
            storage.read(key).ifPresent(result::add);
        }
        return result;
    }

    /** Writes the outcome only while this claim is still current, replacing the visit's previous index. */
    private void finish(Claim claim, String status, GeminiClient.VisitIndex index, float[] vector) {
        tx.executeWithoutResult(s -> {
            // Same lock order as visit edits and deletes: visit, then visit_tagging, then the index tables.
            if (jdbc.sql("SELECT id FROM visit WHERE id = :v FOR UPDATE").param("v", claim.visitId())
                    .query(Long.class).optional().isEmpty()) {
                return;
            }
            LocalDateTime now = Inputs.nowUtc();
            int updated = jdbc.sql("""
                            UPDATE visit_tagging SET status = :s, claim_token = NULL, updated_at = :now
                            WHERE visit_id = :v AND claim_token = :token AND status = 'QUEUED'
                            """)
                    .param("s", status).param("now", now)
                    .param("v", claim.visitId()).param("token", claim.token()).update();
            if (updated == 0) {
                return;
            }
            jdbc.sql("DELETE FROM visit_search_tag WHERE visit_id = :v").param("v", claim.visitId()).update();
            jdbc.sql("DELETE FROM visit_search_doc WHERE visit_id = :v").param("v", claim.visitId()).update();
            if (index == null) {
                return;
            }
            for (String tag : index.tags()) {
                try {
                    jdbc.sql("INSERT INTO visit_search_tag (visit_id, tag) VALUES (:v, :t)")
                            .param("v", claim.visitId()).param("t", tag).update();
                } catch (DuplicateKeyException e) {
                    // The column collation treats two spellings as equal (for example accents); one row is enough.
                }
            }
            jdbc.sql("""
                            INSERT INTO visit_search_doc (visit_id, description, embedding_model, embedding, updated_at)
                            VALUES (:v, :d, :m, :e, :now)
                            """)
                    .param("v", claim.visitId())
                    .param("d", index.description().isBlank() ? null : index.description(), Types.VARCHAR)
                    .param("m", vector == null ? null : gemini.embeddingModel(), Types.VARCHAR)
                    .param("e", vector == null ? null : Vectors.toBytes(vector), Types.BLOB)
                    .param("now", now)
                    .update();
        });
    }
    private void fail(Claim claim) {
        int attempts = claim.attempts() + 1;
        LocalDateTime now = Inputs.nowUtc();
        boolean exhausted = attempts >= MAX_ATTEMPTS;
        jdbc.sql("""
                        UPDATE visit_tagging SET attempts = :a, status = :s, next_attempt_at = :next, claim_token = NULL,
                            updated_at = :now
                        WHERE visit_id = :v AND claim_token = :token AND status = 'QUEUED'
                        """)
                .param("a", attempts).param("s", exhausted ? FAILED : QUEUED)
                .param("next", now.plus(attempts == 1 ? FIRST_RETRY : SECOND_RETRY)).param("now", now)
                .param("v", claim.visitId()).param("token", claim.token()).update();
    }
}
