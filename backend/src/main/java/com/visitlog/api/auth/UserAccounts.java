package com.visitlog.api.auth;

import java.sql.Types;
import java.time.LocalDateTime;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.Inputs;

/** Kakao members in {@code app_user}: found by Kakao member id, created on first login. */
@Service
public class UserAccounts {

    static final String KAKAO = "KAKAO";

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    public UserAccounts(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public static final int NICKNAME_MAX = 20;

    /**
     * {@code demo} is true for the seeded demo users, which have no login provider. {@code onboarded} is false
     * until the member chose a nickname and agreed to the terms.
     */
    public record Me(long id, String nickname, String profileImageUrl, boolean demo, boolean onboarded) {
    }

    /** Onboarding and later nickname edits. {@code termsAgreed} must be true until the terms were agreed once. */
    public record ProfileRequest(String nickname, Boolean termsAgreed) {
    }

    /** The user id for this Kakao member; creates the user on first login and refreshes nickname and image. */
    public long upsertKakao(KakaoOAuthClient.KakaoProfile profile) {
        Long existing = find(profile.id());
        if (existing != null) {
            update(existing, profile);
            return existing;
        }
        try {
            jdbc.sql("""
                            INSERT INTO app_user (handle, created_at, provider, provider_user_id, nickname, profile_image_url)
                            VALUES (:handle, :now, :p, :pid, :n, :img)
                            """)
                    .param("handle", "kakao-" + profile.id())
                    .param("now", Inputs.nowUtc())
                    .param("p", KAKAO)
                    .param("pid", profile.id())
                    .param("n", profile.nickname(), Types.VARCHAR)
                    .param("img", profile.profileImageUrl(), Types.VARCHAR)
                    .update();
        } catch (DuplicateKeyException e) {
            // The same member logged in twice at once; the other request created the row.
        }
        Long created = find(profile.id());
        if (created == null) {
            throw new IllegalStateException("Kakao user row missing after insert");
        }
        return created;
    }

    public Me me(long userId) {
        return jdbc.sql("""
                        SELECT id, handle, provider, nickname, profile_image_url, onboarded_at
                        FROM app_user WHERE id = :id
                        """)
                .param("id", userId)
                .query((rs, n) -> {
                    boolean demo = rs.getString("provider") == null;
                    String nickname = rs.getString("nickname");
                    return new Me(rs.getLong("id"), nickname != null ? nickname : rs.getString("handle"),
                            rs.getString("profile_image_url"), demo, rs.getObject("onboarded_at") != null);
                })
                .optional()
                .orElseThrow(ApiException::unauthorized);
    }

    private Long find(String providerUserId) {
        return jdbc.sql("SELECT id FROM app_user WHERE provider = :p AND provider_user_id = :pid")
                .param("p", KAKAO).param("pid", providerUserId)
                .query(Long.class).optional().orElse(null);
    }

    /** Saves the nickname, records the terms agreement on first use and marks the member onboarded. */
    public Me updateProfile(long userId, ProfileRequest request) {
        if (request == null) {
            throw ApiException.validation("요청 본문이 필요합니다.");
        }
        String nickname = request.nickname() == null ? "" : request.nickname().strip();
        if (nickname.isEmpty() || nickname.length() > NICKNAME_MAX || nickname.matches(".*[\\p{Cc}\\p{Cf}].*")) {
            throw ApiException.validation("닉네임은 1~" + NICKNAME_MAX + "자로 입력해 주세요.");
        }
        return tx.execute(status -> {
            boolean termsAgreed = jdbc.sql("SELECT terms_agreed_at FROM app_user WHERE id = :id FOR UPDATE")
                    .param("id", userId)
                    .query((rs, n) -> rs.getObject("terms_agreed_at") != null)
                    .optional().orElseThrow(ApiException::unauthorized);
            if (!termsAgreed && !Boolean.TRUE.equals(request.termsAgreed())) {
                throw ApiException.validation("서비스 이용약관과 개인정보 수집·이용에 동의해 주세요.");
            }
            LocalDateTime now = Inputs.nowUtc();
            jdbc.sql("""
                            UPDATE app_user SET nickname = :n,
                                terms_agreed_at = COALESCE(terms_agreed_at, :now),
                                onboarded_at = COALESCE(onboarded_at, :now)
                            WHERE id = :id
                            """)
                    .param("n", nickname).param("now", now).param("id", userId).update();
            return me(userId);
        });
    }

    /** Refreshes the Kakao profile; a nickname the member chose at onboarding is kept. */
    private void update(long userId, KakaoOAuthClient.KakaoProfile profile) {
        jdbc.sql("""
                        UPDATE app_user SET profile_image_url = :img,
                            nickname = CASE WHEN onboarded_at IS NULL AND :n IS NOT NULL THEN :n ELSE nickname END
                        WHERE id = :id
                        """)
                .param("n", profile.nickname(), Types.VARCHAR)
                .param("img", profile.profileImageUrl(), Types.VARCHAR)
                .param("id", userId)
                .update();
    }
}
