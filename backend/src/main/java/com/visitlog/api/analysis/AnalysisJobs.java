package com.visitlog.api.analysis;

import java.sql.Types;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.visitlog.api.common.ApiException;

@Repository
public class AnalysisJobs {
    private static final int MAX_ATTEMPTS = 3;
    private static final String DUE = """
            ((status IN ('QUEUED', 'RETRY_WAIT') AND available_at <= CURRENT_TIMESTAMP(6))
                OR (status = 'RUNNING' AND lease_until <= CURRENT_TIMESTAMP(6)))
            """;
    private static final String OWNED = """
            id = :id AND status = 'RUNNING' AND lease_token = :token AND lease_until > CURRENT_TIMESTAMP(6)
            """;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Duration lease;

    public AnalysisJobs(JdbcClient jdbc, PlatformTransactionManager transactions,
                        @Value("${visitlog.analysis.lease:PT60S}") Duration lease) {
        if (lease.isZero() || lease.isNegative()) {
            throw new IllegalArgumentException("Analysis lease must be positive");
        }
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
        this.lease = lease;
    }

    public record Claim(long id, long batchId, long userId, String token, int attempt) {
    }

    private record Candidate(long id, long batchId, int attempts) {
    }

    public void enqueueFirst(long batchId) {
        enqueue(batchId, 1);
    }

    /** The row lock orders competing retry/reanalysis requests for the same batch. */
    public void enqueueNext(long userId, long batchId) {
        tx.executeWithoutResult(ignored -> {
            int revision = lockIdleBatch(userId, batchId);
            enqueue(batchId, revision + 1);
        });
    }

    /** Call within a transaction to serialize photo changes with job publication. */
    public int lockIdleBatch(long userId, long batchId) {
        int revision = jdbc.sql("""
                SELECT analysis_revision FROM upload_batch WHERE id = :b AND user_id = :u FOR UPDATE
                """).param("b", batchId).param("u", userId).query(Integer.class).optional()
                .orElseThrow(ApiException::notFound);
        if (revision > 0) {
            String status = jdbc.sql("SELECT status FROM analysis_job WHERE batch_id = :b AND revision = :r")
                    .param("b", batchId).param("r", revision).query(String.class).single();
            if (!status.equals("READY") && !status.equals("FAILED")) {
                throw new ApiException(HttpStatus.CONFLICT, "ANALYSIS_ACTIVE",
                        "이미 분석이 진행 중입니다.", null);
            }
        }
        return revision;
    }

    private void enqueue(long batchId, int revision) {
        jdbc.sql("""
                INSERT INTO analysis_job (batch_id, revision, status, available_at)
                VALUES (:b, :r, 'QUEUED', CURRENT_TIMESTAMP(6))
                """).param("b", batchId).param("r", revision).update();
        jdbc.sql("UPDATE upload_batch SET analysis_revision = :r WHERE id = :b")
                .param("b", batchId).param("r", revision).update();
    }

    public Optional<Claim> claim() {
        jdbc.sql("""
                UPDATE analysis_job SET status = 'FAILED', lease_token = NULL, lease_until = NULL
                WHERE status = 'RUNNING' AND attempts >= :max AND lease_until <= CURRENT_TIMESTAMP(6)
                """).param("max", MAX_ATTEMPTS).update();
        return jdbc.sql("""
                SELECT id, batch_id, attempts FROM analysis_job
                WHERE attempts < :max AND """ + " " + DUE + " ORDER BY available_at, id LIMIT 1")
                .param("max", MAX_ATTEMPTS)
                .query((rs, row) -> new Candidate(rs.getLong(1), rs.getLong(2), rs.getInt(3)))
                .optional().flatMap(this::tryClaim);
    }

    private Optional<Claim> tryClaim(Candidate candidate) {
        String token = UUID.randomUUID().toString();
        int updated = jdbc.sql("""
                UPDATE analysis_job
                SET status = 'RUNNING', attempts = attempts + 1, lease_token = :token,
                    lease_until = :deadline, processed_photos = 0
                WHERE id = :id AND attempts = :attempts AND """ + " " + DUE)
                .param("token", token).param("deadline", dbNow().plus(lease))
                .param("id", candidate.id()).param("attempts", candidate.attempts()).update();
        if (updated == 0) {
            return Optional.empty();
        }
        long userId = jdbc.sql("SELECT user_id FROM upload_batch WHERE id = :b")
                .param("b", candidate.batchId()).query(Long.class).single();
        return Optional.of(new Claim(candidate.id(), candidate.batchId(), userId, token, candidate.attempts() + 1));
    }

    public boolean progress(Claim claim, int processed) {
        return jdbc.sql("UPDATE analysis_job SET processed_photos = :processed, lease_until = :deadline WHERE " + OWNED)
                .param("processed", processed).param("deadline", dbNow().plus(lease))
                .param("id", claim.id()).param("token", claim.token()).update() == 1;
    }

    public void fail(Claim claim) {
        String status = claim.attempt() >= MAX_ATTEMPTS ? "FAILED" : "RETRY_WAIT";
        int delay = claim.attempt() == 1 ? 5 : 15;
        jdbc.sql("""
                UPDATE analysis_job SET status = :status, available_at = :available,
                    lease_token = NULL, lease_until = NULL WHERE """ + " " + OWNED)
                .param("status", status).param("available", dbNow().plusSeconds(delay))
                .param("id", claim.id()).param("token", claim.token()).update();
    }

    /**
     * The guarded update locks the job through publication. A reclaimer either wins first and
     * changes the token, or observes the terminal state after the entire publication commits.
     */
    public boolean complete(Claim claim, List<Long> sourcePhotoIds, int proposedDrafts, String proposal,
                            Runnable materialize) {
        return complete(claim, sourcePhotoIds, false, proposedDrafts, proposal, materialize, () -> {});
    }

    public boolean complete(Claim claim, List<Long> sourcePhotoIds, boolean pendingPhotos, int proposedDrafts,
                            String proposal, Runnable materialize, Runnable publishHints) {
        return Boolean.TRUE.equals(tx.execute(ignored -> {
            boolean first = jdbc.sql("""
                    SELECT status FROM upload_batch WHERE id = :b AND user_id = :u FOR UPDATE
                    """).param("b", claim.batchId()).param("u", claim.userId()).query(String.class).single()
                    .equals("QUEUED");
            // Deletion holds the same batch lock while removing photos and clearing earlier proposals.
            boolean matchingSources = currentPhotoIds(claim, pendingPhotos).equals(sourcePhotoIds);
            boolean canStoreProposal = !first && !pendingPhotos && matchingSources;
            boolean canPublishDrafts = first || (pendingPhotos && matchingSources);
            int updated = jdbc.sql("""
                    UPDATE analysis_job SET status = 'READY', lease_token = NULL, lease_until = NULL,
                        proposed_drafts = :count, proposal = :proposal WHERE """ + " " + OWNED)
                    .param("count", canStoreProposal ? proposedDrafts : 0)
                    .param("proposal", canStoreProposal ? proposal : null, Types.VARCHAR)
                    .param("id", claim.id()).param("token", claim.token()).update();
            if (updated == 0) {
                return false;
            }
            if (canPublishDrafts) {
                materialize.run();
            }
            if (first) {
                jdbc.sql("UPDATE upload_batch SET status = 'READY' WHERE id = :b AND user_id = :u")
                        .param("b", claim.batchId()).param("u", claim.userId()).update();
            }
            if (canPublishDrafts || canStoreProposal) {
                publishHints.run();
            }
            return true;
        }));
    }

    private List<Long> currentPhotoIds(Claim claim, boolean pendingOnly) {
        return jdbc.sql("""
                SELECT p.id FROM photo p LEFT JOIN draft_photo dp ON dp.photo_id = p.id
                WHERE p.batch_id = :b AND p.user_id = :u AND (:pending = FALSE OR dp.photo_id IS NULL)
                ORDER BY p.upload_order
                """)
                .param("pending", pendingOnly)
                .param("b", claim.batchId()).param("u", claim.userId()).query(Long.class).list();
    }

    private LocalDateTime dbNow() {
        return jdbc.sql("SELECT CURRENT_TIMESTAMP(6)").query(LocalDateTime.class).single();
    }
}
