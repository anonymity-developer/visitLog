package com.visitlog.api.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.visit.VisitDto;
import com.visitlog.api.visit.VisitService;

/** User edits of visit keywords and manual re-classification. Lock order: visit, visit_tagging, visit_keyword. */
@Service
public class VisitKeywordService {

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final VisitService visits;
    private final VisitTagging tagging;
    private final GeminiClient gemini;

    public VisitKeywordService(JdbcClient jdbc, PlatformTransactionManager transactionManager, VisitService visits,
                               VisitTagging tagging, GeminiClient gemini) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.visits = visits;
        this.tagging = tagging;
        this.gemini = gemini;
    }

    public record KeywordsRequest(Integer version, List<String> keywords) {
    }

    /** Replaces every keyword with the user's choice (0..3), bumps the visit version and stops classification. */
    public VisitDto replace(CurrentUser user, long visitId, KeywordsRequest request) {
        if (request == null || request.version() == null) {
            throw ApiException.validation("version이 필요합니다.");
        }
        if (request.keywords() == null) {
            throw ApiException.validation("keywords가 필요합니다.");
        }
        if (request.keywords().size() > Keyword.MAX_PER_VISIT) {
            throw ApiException.validation("키워드는 " + Keyword.MAX_PER_VISIT + "개까지 고를 수 있습니다.");
        }
        List<Keyword> chosen = new ArrayList<>();
        for (String code : request.keywords()) {
            Keyword keyword = Keyword.fromCode(code)
                    .orElseThrow(() -> ApiException.validation("목록에 없는 키워드입니다."));
            if (chosen.contains(keyword)) {
                throw ApiException.validation("같은 키워드를 두 번 고를 수 없습니다.");
            }
            chosen.add(keyword);
        }
        return tx.execute(status -> {
            int updated = jdbc.sql("UPDATE visit SET version = version + 1 WHERE id = :id AND user_id = :u AND version = :v")
                    .param("id", visitId).param("u", user.id()).param("v", request.version()).update();
            if (updated == 0) {
                throw exists(user.id(), visitId) ? ApiException.versionConflict() : ApiException.notFound();
            }
            tagging.reset(visitId, VisitTagging.SKIPPED);
            jdbc.sql("DELETE FROM visit_keyword WHERE visit_id = :v").param("v", visitId).update();
            for (Keyword keyword : chosen) {
                jdbc.sql("INSERT INTO visit_keyword (visit_id, keyword, source) VALUES (:v, :k, 'USER')")
                        .param("v", visitId).param("k", keyword.code()).update();
            }
            return visits.get(user.id(), visitId);
        });
    }

    /** Clears all keywords (AI and USER) and queues the visit for classification again. */
    public VisitDto retag(CurrentUser user, long visitId) {
        if (!gemini.available()) {
            throw ApiException.aiDisabled();
        }
        return Objects.requireNonNull(tx.execute(status -> {
            jdbc.sql("SELECT id FROM visit WHERE id = :id AND user_id = :u FOR UPDATE")
                    .param("id", visitId).param("u", user.id()).query(Long.class).optional()
                    .orElseThrow(ApiException::notFound);
            tagging.reset(visitId, VisitTagging.QUEUED);
            jdbc.sql("DELETE FROM visit_keyword WHERE visit_id = :v").param("v", visitId).update();
            return visits.get(user.id(), visitId);
        }));
    }

    private boolean exists(long userId, long visitId) {
        return jdbc.sql("SELECT id FROM visit WHERE id = :id AND user_id = :u")
                .param("id", visitId).param("u", userId).query(Long.class).optional().isPresent();
    }
}
