package com.visitlog.api.common;

import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import com.visitlog.api.auth.AuthController;
import com.visitlog.api.auth.SessionService;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Resolves the current user.
 * <ol>
 * <li>The {@code VL_SESSION} cookie from Kakao login. Requests that change data must also carry
 * {@code X-Requested-With: VisitLog}; another site can make a browser send the cookie, but not a custom header
 * without a CORS preflight, which this API does not allow.</li>
 * <li>Only when {@code visitlog.auth.demo-header.enabled} is true (tests and local development): the demo
 * {@code X-User-Id} header, or {@code ?u=} on handlers marked {@link QueryUserAllowed}.</li>
 * </ol>
 * Anything else is 401.
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String USER_HEADER = "X-User-Id";
    public static final String USER_QUERY_PARAM = "u";
    public static final String CSRF_HEADER = "X-Requested-With";
    public static final String CSRF_VALUE = "VisitLog";
    static final String ATTRIBUTE = CurrentUser.class.getName();
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final JdbcClient jdbc;
    private final SessionService sessions;
    private final boolean demoEnabled;

    public AuthInterceptor(JdbcClient jdbc, SessionService sessions,
                           @Value("${visitlog.auth.demo-header.enabled:false}") boolean demoEnabled) {
        this.jdbc = jdbc;
        this.sessions = sessions;
        this.demoEnabled = demoEnabled;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Optional<Long> session = sessions.resolve(cookie(request, AuthController.SESSION_COOKIE));
        if (session.isPresent()) {
            if (!SAFE_METHODS.contains(request.getMethod()) && !CSRF_VALUE.equals(request.getHeader(CSRF_HEADER))) {
                throw ApiException.csrfRejected();
            }
            request.setAttribute(ATTRIBUTE, new CurrentUser(session.get()));
            return true;
        }
        if (!demoEnabled) {
            throw ApiException.unauthorized();
        }
        request.setAttribute(ATTRIBUTE, new CurrentUser(demoUser(request, handler)));
        return true;
    }

    private long demoUser(HttpServletRequest request, Object handler) {
        String raw = request.getHeader(USER_HEADER);
        if ((raw == null || raw.isBlank())
                && handler instanceof HandlerMethod method
                && method.hasMethodAnnotation(QueryUserAllowed.class)) {
            raw = request.getParameter(USER_QUERY_PARAM);
        }
        if (raw == null || raw.isBlank()) {
            throw ApiException.unauthorized();
        }
        long userId;
        try {
            userId = Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw ApiException.unauthorized();
        }
        Long count = jdbc.sql("SELECT COUNT(*) FROM app_user WHERE id = :id")
                .param("id", userId)
                .query(Long.class)
                .single();
        if (count == null || count == 0) {
            throw ApiException.unauthorized();
        }
        return userId;
    }

    private static String cookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
