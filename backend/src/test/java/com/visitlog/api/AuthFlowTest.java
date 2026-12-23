package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import jakarta.servlet.http.Cookie;

/** Kakao login against a local fake of kauth/kapi, with the demo header turned off as in production. */
class AuthFlowTest extends ApiTestSupport {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final List<String> TOKEN_REQUESTS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger TOKEN_STATUS = new AtomicInteger(200);
    private static final AtomicReference<String> PROFILE = new AtomicReference<>();
    private static final HttpServer KAKAO = server();
    private static final String REDIRECT = "http://localhost:5173/api/v1/auth/kakao/callback";

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        String base = "http://127.0.0.1:" + KAKAO.getAddress().getPort();
        registry.add("visitlog.auth.kakao.client-id", () -> "synthetic-rest-key");
        registry.add("visitlog.auth.kakao.client-secret", () -> "synthetic-secret");
        registry.add("visitlog.auth.kakao.redirect-uri", () -> REDIRECT);
        registry.add("visitlog.auth.kakao.auth-base", () -> base);
        registry.add("visitlog.auth.kakao.api-base", () -> base);
        registry.add("visitlog.auth.demo-header.enabled", () -> false);
    }

    @AfterAll
    static void stop() {
        KAKAO.stop(0);
    }

    @BeforeEach
    void reset() {
        jdbc.sql("DELETE FROM user_session").update();
        jdbc.sql("DELETE FROM place WHERE user_id IN (SELECT id FROM app_user WHERE provider IS NOT NULL)").update();
        jdbc.sql("DELETE FROM app_user WHERE provider IS NOT NULL").update();
        TOKEN_REQUESTS.clear();
        TOKEN_STATUS.set(200);
        PROFILE.set(profile(4242L, "카카오 사용자", "https://k.kakaocdn.net/thumb.jpg"));
    }

    @Test
    void kakaoLoginCreatesAMemberAndAnHttpOnlySessionThatEndsOnLogout() throws Exception {
        mvc.perform(get("/api/v1/auth/config")).andExpect(status().isOk())
                .andExpect(jsonPath("$.kakao").value(true)).andExpect(jsonPath("$.demo").value(false));

        Cookie session = login("code-1");
        assertThat(TOKEN_REQUESTS).hasSize(1);
        Map<String, String> form = form(TOKEN_REQUESTS.get(0));
        assertThat(form).containsEntry("grant_type", "authorization_code").containsEntry("code", "code-1")
                .containsEntry("client_id", "synthetic-rest-key").containsEntry("client_secret", "synthetic-secret")
                .containsEntry("redirect_uri", REDIRECT);
        // Only the hash of the cookie token is stored.
        String stored = jdbc.sql("SELECT token_hash FROM user_session").query(String.class).single();
        assertThat(stored).hasSize(64).isNotEqualTo(session.getValue());

        long id = json(mvc.perform(get("/api/v1/auth/me").cookie(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.nickname").value("카카오 사용자"))
                .andExpect(jsonPath("$.profileImageUrl").value("https://k.kakaocdn.net/thumb.jpg"))
                .andExpect(jsonPath("$.demo").value(false))).get("id").asLong();
        assertThat(id).isGreaterThan(2);

        // Logging in again finds the same member and refreshes the profile.
        PROFILE.set(profile(4242L, "새 닉네임", null));
        Cookie second = login("code-2");
        mvc.perform(get("/api/v1/auth/me").cookie(second)).andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.nickname").value("새 닉네임"))
                .andExpect(jsonPath("$.profileImageUrl").isEmpty());
        assertThat(countRows("SELECT COUNT(*) FROM app_user WHERE provider = 'KAKAO'")).isEqualTo(1);

        MvcResult logout = mvc.perform(post("/api/v1/auth/logout").cookie(second)).andExpect(status().isNoContent())
                .andReturn();
        assertThat(logout.getResponse().getHeader("Set-Cookie")).contains("VL_SESSION=").contains("Max-Age=0");
        mvc.perform(get("/api/v1/auth/me").cookie(second)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").cookie(session)).andExpect(status().isOk()); // the other device
    }

    @Test
    void firstLoginNeedsOnboardingAndTheChosenNicknameSurvivesLaterLogins() throws Exception {
        Cookie session = login("code-onboard");
        mvc.perform(get("/api/v1/auth/me").cookie(session)).andExpect(jsonPath("$.onboarded").value(false));

        String noTerms = "{\"nickname\":\"여행자\",\"termsAgreed\":false}";
        mvc.perform(put("/api/v1/auth/profile").cookie(session).header("X-Requested-With", "VisitLog")
                .contentType(MediaType.APPLICATION_JSON).content(noTerms)).andExpect(status().isBadRequest());
        String tooLong = "{\"nickname\":\"" + "가".repeat(21) + "\",\"termsAgreed\":true}";
        mvc.perform(put("/api/v1/auth/profile").cookie(session).header("X-Requested-With", "VisitLog")
                .contentType(MediaType.APPLICATION_JSON).content(tooLong)).andExpect(status().isBadRequest());
        String ok = "{\"nickname\":\"  여행자  \",\"termsAgreed\":true}";
        mvc.perform(put("/api/v1/auth/profile").cookie(session).contentType(MediaType.APPLICATION_JSON).content(ok))
                .andExpect(status().isForbidden()); // writes need the app header
        mvc.perform(put("/api/v1/auth/profile").cookie(session).header("X-Requested-With", "VisitLog")
                        .contentType(MediaType.APPLICATION_JSON).content(ok))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value("여행자"))
                .andExpect(jsonPath("$.onboarded").value(true));

        // Kakao still sends its own nickname, but the one chosen at onboarding stays.
        PROFILE.set(profile(4242L, "카카오가 준 이름", null));
        Cookie again = login("code-again");
        mvc.perform(get("/api/v1/auth/me").cookie(again)).andExpect(jsonPath("$.nickname").value("여행자"))
                .andExpect(jsonPath("$.onboarded").value(true));
        // Terms stay agreed, so a later nickname edit does not need them again.
        mvc.perform(put("/api/v1/auth/profile").cookie(again).header("X-Requested-With", "VisitLog")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"새이름\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.nickname").value("새이름"));
    }

    @Test
    void stateMismatchCancelAndKakaoFailureNeverStartASession() throws Exception {
        String state = startLogin().getValue();
        mvc.perform(get("/api/v1/auth/kakao/callback").param("code", "c").param("state", "forged")
                        .cookie(new Cookie("VL_OAUTH_STATE", state)))
                .andExpect(status().isFound()).andExpect(header().string("Location", "/login?error=state"));
        mvc.perform(get("/api/v1/auth/kakao/callback").param("code", "c").param("state", state))
                .andExpect(header().string("Location", "/login?error=state"));
        mvc.perform(get("/api/v1/auth/kakao/callback").param("error", "access_denied").param("state", state)
                        .cookie(new Cookie("VL_OAUTH_STATE", state)))
                .andExpect(header().string("Location", "/login?error=cancelled"));
        TOKEN_STATUS.set(401);
        mvc.perform(get("/api/v1/auth/kakao/callback").param("code", "c").param("state", state)
                        .cookie(new Cookie("VL_OAUTH_STATE", state)))
                .andExpect(header().string("Location", "/login?error=kakao"));
        assertThat(countRows("SELECT COUNT(*) FROM user_session")).isZero();
        assertThat(countRows("SELECT COUNT(*) FROM app_user WHERE provider IS NOT NULL")).isZero();
    }

    @Test
    void demoHeaderIsIgnoredAndWritesNeedTheAppHeaderAndExpiredSessionsAreRejected() throws Exception {
        mvc.perform(get("/api/v1/places").header("X-User-Id", "1")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());

        Cookie session = login("code-3");
        mvc.perform(get("/api/v1/places").cookie(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty()); // a new member sees none of the demo data
        String place = "{\"name\":\"합성 장소\",\"latitude\":null,\"longitude\":null}";
        mvc.perform(post("/api/v1/places").cookie(session).contentType(MediaType.APPLICATION_JSON).content(place))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("CSRF_REJECTED"));
        mvc.perform(post("/api/v1/places").cookie(session).header("X-Requested-With", "VisitLog")
                .contentType(MediaType.APPLICATION_JSON).content(place)).andExpect(status().isCreated());

        jdbc.sql("UPDATE user_session SET expires_at = :t").param("t", LocalDateTime.of(2020, 1, 1, 0, 0)).update();
        mvc.perform(get("/api/v1/auth/me").cookie(session)).andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ helpers

    private Cookie startLogin() throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/auth/kakao/login")).andExpect(status().isFound()).andReturn();
        String location = result.getResponse().getHeader("Location");
        assertThat(location).contains("/oauth/authorize?").contains("client_id=synthetic-rest-key")
                .contains("response_type=code");
        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie).startsWith("VL_OAUTH_STATE=").contains("HttpOnly").contains("SameSite=Lax");
        String state = setCookie.substring("VL_OAUTH_STATE=".length(), setCookie.indexOf(';'));
        assertThat(location).contains("state=" + state);
        return new Cookie("VL_OAUTH_STATE", state);
    }

    private Cookie login(String code) throws Exception {
        Cookie state = startLogin();
        MvcResult result = mvc.perform(get("/api/v1/auth/kakao/callback").param("code", code)
                        .param("state", state.getValue()).cookie(state))
                .andExpect(status().isFound()).andExpect(header().string("Location", "/")).andReturn();
        String sessionCookie = result.getResponse().getHeaders("Set-Cookie").stream()
                .filter(c -> c.startsWith("VL_SESSION=")).findFirst().orElseThrow();
        assertThat(sessionCookie).contains("HttpOnly").contains("Secure").contains("SameSite=Lax").contains("Path=/");
        return new Cookie("VL_SESSION", sessionCookie.substring("VL_SESSION=".length(), sessionCookie.indexOf(';')));
    }

    private static String profile(long id, String nickname, String image) {
        try {
            Map<String, Object> profile = image == null ? Map.of("nickname", nickname)
                    : Map.of("nickname", nickname, "thumbnail_image_url", image);
            return MAPPER.writeValueAsString(Map.of("id", id, "kakao_account", Map.of("profile", profile)));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, String> form(String body) {
        return Arrays.stream(body.split("&")).map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(p -> URLDecoder.decode(p[0], StandardCharsets.UTF_8),
                        p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
    }

    private static HttpServer server() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/oauth/token", exchange -> {
                try (exchange) {
                    TOKEN_REQUESTS.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    if (TOKEN_STATUS.get() != 200) {
                        exchange.sendResponseHeaders(TOKEN_STATUS.get(), -1);
                        return;
                    }
                    byte[] body = "{\"access_token\":\"synthetic-access\",\"token_type\":\"bearer\"}"
                            .getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.createContext("/v2/user/me", exchange -> {
                try (exchange) {
                    if (!"Bearer synthetic-access".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                        exchange.sendResponseHeaders(401, -1);
                        return;
                    }
                    byte[] body = PROFILE.get().getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
