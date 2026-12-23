package com.visitlog.api.ai;

/**
 * The provider could not be reached or returned something unusable. Distinct from a valid but empty answer,
 * so callers can retry (worker), map to 502 (journal draft) or fall back to plain text search.
 * The message is a fixed description; it never carries prompts, response bodies or keys.
 */
public class AiUnavailableException extends Exception {

    public AiUnavailableException(String message) {
        super(message, null, false, false);
    }
}
