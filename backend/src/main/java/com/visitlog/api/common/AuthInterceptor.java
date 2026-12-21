package com.visitlog.api.common;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Authentication stub: resolves {@code X-User-Id} to an existing app_user or rejects with 401.
 * Replace only this class when real login is introduced.
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    public static final String USER_HEADER = "X-User-Id";
    public static final String USER_QUERY_PARAM = "u";
    static final String ATTRIBUTE = CurrentUser.class.getName();

    private final JdbcClient jdbc;

    public AuthInterceptor(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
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
        request.setAttribute(ATTRIBUTE, new CurrentUser(userId));
        return true;
    }
}
