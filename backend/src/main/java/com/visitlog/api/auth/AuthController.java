package com.visitlog.api.auth;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.CurrentUser;

/**
 * Kakao login with a server-side authorization code exchange and an HttpOnly session cookie.
 * {@code /config}, {@code /kakao/**} and {@code /logout} are reachable without a session (see WebConfig).
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public static final String SESSION_COOKIE = "VL_SESSION";
    static final String STATE_COOKIE = "VL_OAUTH_STATE";
    private static final String STATE_PATH = "/api/v1/auth/kakao";

    private final SecureRandom random = new SecureRandom();
    private final KakaoOAuthClient kakao;
    private final SessionService sessions;
    private final UserAccounts accounts;
    private final boolean cookieSecure;
    private final boolean demoEnabled;
    private final String afterLogin;

    public AuthController(KakaoOAuthClient kakao, SessionService sessions, UserAccounts accounts,
                          @Value("${visitlog.auth.cookie-secure:true}") boolean cookieSecure,
                          @Value("${visitlog.auth.demo-header.enabled:false}") boolean demoEnabled,
                          @Value("${visitlog.auth.after-login-url:/}") String afterLogin) {
        this.kakao = kakao;
        this.sessions = sessions;
        this.accounts = accounts;
        this.cookieSecure = cookieSecure;
        this.demoEnabled = demoEnabled;
        this.afterLogin = afterLogin;
    }

    /** Which sign-in options the login page shows. */
    @GetMapping("/config")
    Map<String, Boolean> config() {
        Map<String, Boolean> result = new LinkedHashMap<>();
        result.put("kakao", kakao.enabled());
        result.put("demo", demoEnabled);
        return result;
    }

    /** Starts Kakao login: a random state goes into a short-lived cookie and into the authorize URL. */
    @GetMapping("/kakao/login")
    ResponseEntity<Void> login() {
        if (!kakao.enabled()) {
            return redirect("/login?error=disabled", null);
        }
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        ResponseCookie cookie = cookie(STATE_COOKIE, state, STATE_PATH, Duration.ofMinutes(10));
        return ResponseEntity.status(HttpStatus.FOUND).location(kakao.authorizeUri(state))
                .header(HttpHeaders.SET_COOKIE, cookie.toString()).build();
    }

    /** Kakao's redirect: checks the state, reads the profile, signs the member in and goes to the app. */
    @GetMapping("/kakao/callback")
    ResponseEntity<Void> callback(@RequestParam(name = "code", required = false) String code,
                                  @RequestParam(name = "state", required = false) String state,
                                  @RequestParam(name = "error", required = false) String error,
                                  @CookieValue(name = STATE_COOKIE, required = false) String expected) {
        ResponseCookie clearState = cookie(STATE_COOKIE, "", STATE_PATH, Duration.ZERO);
        if (error != null) {
            return redirect("/login?error=cancelled", clearState);
        }
        if (state == null || expected == null || !MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8))) {
            return redirect("/login?error=state", clearState);
        }
        if (code == null || code.isBlank() || code.length() > 1000) {
            return redirect("/login?error=kakao", clearState);
        }
        KakaoOAuthClient.KakaoProfile profile;
        try {
            // Outside any transaction: two HTTP calls to Kakao.
            profile = kakao.fetchProfile(code);
        } catch (KakaoOAuthClient.KakaoLoginException e) {
            return redirect("/login?error=kakao", clearState);
        }
        long userId = accounts.upsertKakao(profile);
        String token = sessions.create(userId);
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(afterLogin))
                .header(HttpHeaders.SET_COOKIE, clearState.toString())
                .header(HttpHeaders.SET_COOKIE, cookie(SESSION_COOKIE, token, "/", SessionService.LIFETIME).toString())
                .build();
    }

    @GetMapping("/me")
    UserAccounts.Me me(CurrentUser user) {
        return accounts.me(user.id());
    }

    /** Onboarding (first login) and later nickname edits. */
    @PutMapping("/profile")
    UserAccounts.Me profile(CurrentUser user, @RequestBody UserAccounts.ProfileRequest request) {
        return accounts.updateProfile(user.id(), request);
    }

    /** Ends the session (if any) and clears the cookie. Always 204, so a stale page can log out too. */
    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = SESSION_COOKIE, required = false) String token) {
        sessions.delete(token);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie(SESSION_COOKIE, "", "/", Duration.ZERO).toString()).build();
    }

    private ResponseEntity<Void> redirect(String location, ResponseCookie cookie) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.FOUND).location(URI.create(location));
        if (cookie != null) {
            builder.header(HttpHeaders.SET_COOKIE, cookie.toString());
        }
        return builder.build();
    }

    private ResponseCookie cookie(String name, String value, String path, Duration maxAge) {
        return ResponseCookie.from(name, value).httpOnly(true).secure(cookieSecure).sameSite("Lax").path(path)
                .maxAge(maxAge).build();
    }
}
