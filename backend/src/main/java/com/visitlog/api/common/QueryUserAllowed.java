package com.visitlog.api.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Phase 1 demo only: lets the handler accept the user id from the {@code u} query
 * parameter when the {@code X-User-Id} header is absent (browser {@code <img>} requests).
 * Ownership checks are unchanged.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface QueryUserAllowed {
}
