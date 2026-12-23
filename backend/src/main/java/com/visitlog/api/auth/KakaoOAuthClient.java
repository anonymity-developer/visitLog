package com.visitlog.api.auth;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Kakao Login (OAuth 2.0 authorization code) adapter. Called outside any DB transaction. Only status codes and
 * exception class names are logged; never codes, tokens, member ids or nicknames.
 */
@Component
public class KakaoOAuthClient {

    private static final Logger log = LoggerFactory.getLogger(KakaoOAuthClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json;
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final String authBase;
    private final String apiBase;

    /** Profile fields kept after login. {@code profileImageUrl} may be null when the user did not consent. */
    public record KakaoProfile(String id, String nickname, String profileImageUrl) {
    }

    public static class KakaoLoginException extends Exception {
        public KakaoLoginException(String message) {
            super(message, null, false, false);
        }
    }

    public KakaoOAuthClient(ObjectMapper json,
                            @Value("${visitlog.auth.kakao.client-id:${visitlog.place.kakao.api-key:}}") String clientId,
                            @Value("${visitlog.auth.kakao.client-secret:}") String clientSecret,
                            @Value("${visitlog.auth.kakao.redirect-uri:}") String redirectUri,
                            @Value("${visitlog.auth.kakao.auth-base:https://kauth.kakao.com}") String authBase,
                            @Value("${visitlog.auth.kakao.api-base:https://kapi.kakao.com}") String apiBase) {
        this.json = json;
        this.clientId = clientId == null ? "" : clientId.strip();
        this.clientSecret = clientSecret == null ? "" : clientSecret.strip();
        this.redirectUri = redirectUri == null ? "" : redirectUri.strip();
        this.authBase = authBase;
        this.apiBase = apiBase;
    }

    /** Login needs the REST API key and a redirect URI registered in the Kakao developer console. */
    public boolean enabled() {
        return !clientId.isBlank() && !redirectUri.isBlank();
    }

    public URI authorizeUri(String state) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("response_type", "code");
        query.put("client_id", clientId);
        query.put("redirect_uri", redirectUri);
        query.put("state", state);
        return URI.create(authBase + "/oauth/authorize?" + form(query));
    }

    /** Exchanges the authorization code and reads the member profile. The access token is not kept. */
    public KakaoProfile fetchProfile(String code) throws KakaoLoginException {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("grant_type", "authorization_code");
        body.put("client_id", clientId);
        body.put("redirect_uri", redirectUri);
        body.put("code", code);
        if (!clientSecret.isBlank()) {
            body.put("client_secret", clientSecret);
        }
        JsonNode token = send(HttpRequest.newBuilder(URI.create(authBase + "/oauth/token")).timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded;charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(form(body))).build(), "token");
        String accessToken = token.path("access_token").asText("");
        if (accessToken.isBlank()) {
            throw new KakaoLoginException("no access token");
        }
        JsonNode me = send(HttpRequest.newBuilder(URI.create(apiBase + "/v2/user/me")).timeout(TIMEOUT)
                .header("Authorization", "Bearer " + accessToken).GET().build(), "profile");
        return parseProfile(me);
    }

    static KakaoProfile parseProfile(JsonNode me) throws KakaoLoginException {
        JsonNode id = me.path("id");
        if (!id.isIntegralNumber() && !(id.isTextual() && id.asText().matches("\\d{1,20}"))) {
            throw new KakaoLoginException("no member id");
        }
        JsonNode profile = me.path("kakao_account").path("profile");
        String nickname = firstText(profile.path("nickname"), me.path("properties").path("nickname"));
        String image = firstText(profile.path("thumbnail_image_url"), me.path("properties").path("thumbnail_image"));
        if (image != null && !image.startsWith("https://")) {
            image = null; // Only https images are shown in the app.
        }
        return new KakaoProfile(id.asText(), truncate(nickname, 100), truncate(image, 500));
    }

    private JsonNode send(HttpRequest request, String step) throws KakaoLoginException {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                log.warn("Kakao {} request returned HTTP {}", step, response.statusCode());
                throw new KakaoLoginException(step + " status " + response.statusCode());
            }
            return json.readTree(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new KakaoLoginException("interrupted");
        } catch (IOException e) {
            log.warn("Kakao {} request failed ({})", step, e.getClass().getSimpleName());
            throw new KakaoLoginException(step + " failed");
        }
    }

    private static String firstText(JsonNode... nodes) {
        for (JsonNode node : nodes) {
            if (node.isTextual() && !node.asText().isBlank()) {
                return node.asText().strip();
            }
        }
        return null;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private static String form(Map<String, String> values) {
        return values.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
