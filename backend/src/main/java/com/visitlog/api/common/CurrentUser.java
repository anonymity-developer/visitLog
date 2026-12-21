package com.visitlog.api.common;

/** Authenticated user resolved by {@link AuthInterceptor}. Inject as a controller method argument. */
public record CurrentUser(long id) {
}
