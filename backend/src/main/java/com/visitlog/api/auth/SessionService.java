package com.visitlog.api.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import com.visitlog.api.common.Inputs;

/**
 * Login sessions in {@code user_session}. The cookie carries a random 256-bit token; the table stores only its
 * SHA-256, so neither logs nor a database copy expose a usable cookie.
 */
@Service
public class SessionService {

    public static final Duration LIFETIME = Duration.ofDays(30);

    private final SecureRandom random = new SecureRandom();
    private final JdbcClient jdbc;

    public SessionService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Starts a session and returns the raw token for the cookie. Expired sessions of the user are removed. */
    public String create(long userId) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        LocalDateTime now = Inputs.nowUtc();
        jdbc.sql("DELETE FROM user_session WHERE user_id = :u AND expires_at <= :now")
                .param("u", userId).param("now", now).update();
        jdbc.sql("""
                        INSERT INTO user_session (token_hash, user_id, created_at, expires_at)
                        VALUES (:h, :u, :now, :exp)
                        """)
                .param("h", hash(token)).param("u", userId).param("now", now).param("exp", now.plus(LIFETIME))
                .update();
        return token;
    }

    /** The user of a live session, or empty for unknown, malformed or expired tokens. */
    public Optional<Long> resolve(String token) {
        if (token == null || token.isBlank() || token.length() > 100) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        SELECT s.user_id FROM user_session s JOIN app_user u ON u.id = s.user_id
                        WHERE s.token_hash = :h AND s.expires_at > :now
                        """)
                .param("h", hash(token)).param("now", Inputs.nowUtc())
                .query(Long.class).optional();
    }

    public void delete(String token) {
        if (token != null && !token.isBlank() && token.length() <= 100) {
            jdbc.sql("DELETE FROM user_session WHERE token_hash = :h").param("h", hash(token)).update();
        }
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
