package com.visitlog.api.ai;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import com.visitlog.api.common.ApiException;

/**
 * Maps search text to keyword codes: the fixed dictionary first, then the model when the dictionary finds nothing.
 * Answers (including empty ones) are cached in memory for ten minutes; provider failures are not.
 */
@Component
public class QueryInterpreter {

    public static final int QUERY_MAX = 50;
    static final long CACHE_TTL_MILLIS = 10 * 60 * 1000L;
    static final int CACHE_MAX = 500;
    static final long FAILURE_TTL_MILLIS = 30_000L;
    static final int MODEL_CALLS_PER_MINUTE = 30;
    private static final long WAIT_SECONDS = 10;

    private final Map<String, CompletableFuture<List<String>>> inFlight = new ConcurrentHashMap<>();
    private final Deque<Long> modelCalls = new ArrayDeque<>();

    private final GeminiClient gemini;
    private final Map<String, Cached> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > CACHE_MAX;
        }
    };

    private record Cached(List<String> codes, long expiresAt) {
    }

    public QueryInterpreter(GeminiClient gemini) {
        this.gemini = gemini;
    }

    /** Trimmed search text, or null when blank. Longer than {@link #QUERY_MAX} characters is a validation error. */
    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.strip();
        if (trimmed.length() > QUERY_MAX) {
            throw ApiException.validation("검색어는 " + QUERY_MAX + "자 이하여야 합니다.");
        }
        return trimmed;
    }

    /** Keyword codes in {@link Keyword} order. {@code query} must already be normalized (non-null). */
    public List<String> interpret(String query) {
        String key = query.toLowerCase(Locale.ROOT);
        Cached hit = cached(key);
        if (hit != null) {
            return hit.codes();
        }
        List<String> dictionary = dictionary(key);
        if (!dictionary.isEmpty() || !gemini.available()) {
            store(key, dictionary, CACHE_TTL_MILLIS);
            return dictionary;
        }
        // One model call per text at a time: the search bar and the list page ask for the same text together.
        CompletableFuture<List<String>> mine = new CompletableFuture<>();
        CompletableFuture<List<String>> running = inFlight.putIfAbsent(key, mine);
        if (running != null) {
            try {
                return running.get(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return List.of();
            } catch (ExecutionException | TimeoutException e) {
                return List.of();
            }
        }
        List<String> codes = List.of();
        try {
            Cached again = cached(key);
            if (again != null) {
                codes = again.codes();
            } else if (!takeModelCall()) {
                codes = List.of(); // Over the process-wide budget: dictionary and text search only, not cached.
            } else {
                try {
                    // Outside any lock and any transaction: the call can take seconds.
                    codes = gemini.classifyQuery(query).stream().sorted().map(Keyword::code).toList();
                    store(key, codes, CACHE_TTL_MILLIS);
                } catch (AiUnavailableException e) {
                    // Remember the failure briefly so a provider outage does not stall every page request.
                    store(key, codes, FAILURE_TTL_MILLIS);
                }
            }
        } finally {
            inFlight.remove(key, mine);
            mine.complete(codes);
        }
        return codes;
    }

    private Cached cached(String key) {
        synchronized (cache) {
            Cached hit = cache.get(key);
            return hit != null && hit.expiresAt() > System.currentTimeMillis() ? hit : null;
        }
    }

    private void store(String key, List<String> codes, long ttlMillis) {
        synchronized (cache) {
            cache.put(key, new Cached(codes, System.currentTimeMillis() + ttlMillis));
        }
    }

    /** At most {@link #MODEL_CALLS_PER_MINUTE} search interpretations per rolling minute for the whole process. */
    private boolean takeModelCall() {
        long now = System.currentTimeMillis();
        synchronized (modelCalls) {
            while (!modelCalls.isEmpty() && modelCalls.peekFirst() <= now - 60_000L) {
                modelCalls.pollFirst();
            }
            if (modelCalls.size() >= MODEL_CALLS_PER_MINUTE) {
                return false;
            }
            modelCalls.addLast(now);
            return true;
        }
    }

    /**
     * Label or a synonym of two or more characters anywhere in the text, or a one-character synonym equal to a
     * whitespace-separated word ("부산" does not mean 산, "바다" does not mean 바). Latin-letter terms must be whole
     * words ("seattle" does not mean sea).
     */
    static List<String> dictionary(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> tokens = Arrays.asList(lower.split("\\s+"));
        Set<String> latinWords = Set.of(lower.split("[^a-z]+"));
        return Arrays.stream(Keyword.values())
                .filter(keyword -> Stream.concat(Stream.of(keyword.label()), keyword.synonyms().stream())
                        .map(term -> term.toLowerCase(Locale.ROOT))
                        .anyMatch(term -> term.matches("[a-z]+") ? latinWords.contains(term)
                                : term.length() >= 2 ? lower.contains(term) : tokens.contains(term)))
                .map(Keyword::code)
                .toList();
    }
}
