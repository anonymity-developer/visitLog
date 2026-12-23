package com.visitlog.api.ai;

import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.visitlog.api.common.ApiException;
import com.visitlog.api.common.Inputs;

/**
 * Turns search text into what the AI adds to a search: related terms from the model ("햄버거" → 피자, 치킨…) and
 * the query embedding. A successful answer is stored in {@code search_interpretation}, so the same text always
 * searches the same way and the model is asked once per text (again only when the configured model changes).
 * Missing parts are asked in parallel, outside any transaction. Lookups are also cached in memory for ten minutes;
 * a provider failure is remembered for 30 seconds and leaves that part empty, so search falls back to plain text
 * matching instead of failing.
 */
@Component
public class QueryInterpreter {

    private static final Logger log = LoggerFactory.getLogger(QueryInterpreter.class);

    public static final int QUERY_MAX = 50;

    /**
     * Version of the expansion prompt, stored with the terms: stored terms of an older prompt are asked again.
     * Bump it whenever EXPAND_PROMPT changes meaning.
     */
    static final String EXPAND_VERSION = "expand-v2";

    /**
     * Related terms that match almost any visit ("식당" matches every restaurant), so they are never used to widen
     * a search even if the model returns them. The search text itself still matches them in tiers 1-2.
     */
    static final java.util.Set<String> GENERIC_TERMS = java.util.Set.of(
            "식당", "음식점", "맛집", "음식", "외식", "장소", "여행", "명소", "가게", "나들이", "데이트");
    static final long CACHE_TTL_MILLIS = 10 * 60 * 1000L;
    static final int CACHE_MAX = 500;
    static final long FAILURE_TTL_MILLIS = 30_000L;
    static final int MODEL_CALLS_PER_MINUTE = 30;
    private static final long WAIT_SECONDS = 12;

    /** What the AI contributed to one search. {@code vector} is null when vector search is unavailable. */
    public record Interpretation(List<String> terms, float[] vector) {
        public static final Interpretation NONE = new Interpretation(List.of(), null);
    }

    private record Cached(Interpretation value, long expiresAt) {
    }

    private final GeminiClient gemini;
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final ExecutorService calls = Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "search-ai");
        thread.setDaemon(true);
        return thread;
    });
    private final Map<String, CompletableFuture<Interpretation>> inFlight = new ConcurrentHashMap<>();
    private final Deque<Long> modelCalls = new ArrayDeque<>();
    private final Map<String, Cached> cache = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
            return size() > CACHE_MAX;
        }
    };

    public QueryInterpreter(GeminiClient gemini, JdbcClient jdbc, ObjectMapper json) {
        this.gemini = gemini;
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Forgets the in-memory layer only; stored interpretations stay. */
    public void clearMemoryCache() {
        synchronized (cache) {
            cache.clear();
        }
    }

    @PreDestroy
    void shutdown() {
        calls.shutdownNow();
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

    /** {@code query} must already be normalized (non-null). Never throws for provider problems. */
    public Interpretation interpret(String query) {
        if (!gemini.available()) {
            return Interpretation.NONE;
        }
        String key = query.toLowerCase(Locale.ROOT);
        Cached hit = cached(key);
        if (hit != null) {
            return hit.value();
        }
        // One model round per text at a time: the list page and its next page can ask for the same text together.
        CompletableFuture<Interpretation> mine = new CompletableFuture<>();
        CompletableFuture<Interpretation> running = inFlight.putIfAbsent(key, mine);
        if (running != null) {
            try {
                return running.get(WAIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Interpretation.NONE;
            } catch (ExecutionException | TimeoutException e) {
                return Interpretation.NONE;
            }
        }
        Interpretation result = Interpretation.NONE;
        try {
            Cached again = cached(key);
            result = again != null ? again.value() : resolve(key, query);
        } finally {
            inFlight.remove(key, mine);
            mine.complete(result);
        }
        return result;
    }

    /** A stored interpretation; a part is null until it was answered by the named model. */
    private record Stored(List<String> terms, String termsModel, float[] vector, String embeddingModel) {
        static final Stored EMPTY = new Stored(null, null, null, null);
    }

    /** The stored answer when it is complete for the configured models; otherwise asks only the missing parts. */
    private Interpretation resolve(String key, String query) {
        Stored stored = load(key);
        boolean needTerms = stored.terms() == null || !termsModel().equals(stored.termsModel());
        boolean needVector = gemini.embeddingAvailable()
                && (stored.vector() == null || !gemini.embeddingModel().equals(stored.embeddingModel()));
        if (!needTerms && !needVector) {
            Interpretation result = usable(stored);
            remember(key, result, CACHE_TTL_MILLIS);
            return result;
        }
        if (!takeModelCall()) {
            return usable(stored); // Over the process-wide budget: whatever is stored, not cached.
        }
        return ask(key, query, stored, needTerms, needVector);
    }

    private Interpretation usable(Stored stored) {
        boolean termsCurrent = stored.terms() != null && termsModel().equals(stored.termsModel());
        boolean vectorCurrent = gemini.embeddingAvailable() && stored.vector() != null
                && gemini.embeddingModel().equals(stored.embeddingModel());
        List<String> terms = termsCurrent
                ? stored.terms().stream().filter(term -> !GENERIC_TERMS.contains(term)).toList()
                : List.<String>of();
        return new Interpretation(terms, vectorCurrent ? stored.vector() : null);
    }

    /** Model and prompt version the stored terms must match. */
    private String termsModel() {
        return gemini.model() + "/" + EXPAND_VERSION;
    }

    private Interpretation ask(String key, String query, Stored stored, boolean needTerms, boolean needVector) {
        CompletableFuture<List<String>> terms = needTerms ? CompletableFuture.supplyAsync(() -> {
            try {
                return gemini.expandQuery(query);
            } catch (AiUnavailableException e) {
                return null;
            }
        }, calls) : CompletableFuture.completedFuture(null);
        CompletableFuture<float[]> vector = needVector ? CompletableFuture.supplyAsync(() -> {
            try {
                return gemini.embed(query, true);
            } catch (AiUnavailableException e) {
                return null;
            }
        }, calls) : CompletableFuture.completedFuture(null);
        List<String> expanded = join(terms);
        float[] embedded = join(vector);
        boolean failed = (needTerms && expanded == null) || (needVector && embedded == null);
        if (failed) {
            log.warn("Search interpretation partly failed (terms: {}, vector: {})",
                    !needTerms || expanded != null, !needVector || embedded != null);
        }
        Stored merged = new Stored(
                expanded != null ? expanded : stored.terms(),
                expanded != null ? termsModel() : stored.termsModel(),
                embedded != null ? embedded : stored.vector(),
                embedded != null ? gemini.embeddingModel() : stored.embeddingModel());
        if (expanded != null || embedded != null) {
            save(key, merged);
        }
        Interpretation result = usable(merged);
        // A failed part is asked again after a short pause instead of stalling every page request meanwhile.
        remember(key, result, failed ? FAILURE_TTL_MILLIS : CACHE_TTL_MILLIS);
        return result;
    }

    private Stored load(String key) {
        try {
            return jdbc.sql("""
                            SELECT terms, terms_model, embedding, embedding_model
                            FROM search_interpretation WHERE query_key = :k
                            """)
                    .param("k", key)
                    .query((rs, n) -> new Stored(parseTerms(rs.getString("terms")), rs.getString("terms_model"),
                            Vectors.fromBytes(rs.getBytes("embedding")), rs.getString("embedding_model")))
                    .optional().orElse(Stored.EMPTY);
        } catch (DataAccessException e) {
            log.warn("Reading a stored search interpretation failed ({})", e.getClass().getSimpleName());
            return Stored.EMPTY;
        }
    }

    /** Upsert outside any transaction; a failure only means the model is asked again next time. */
    private void save(String key, Stored value) {
        try {
            String terms = value.terms() == null ? null : json.writeValueAsString(value.terms());
            byte[] vector = value.vector() == null ? null : Vectors.toBytes(value.vector());
            LocalDateTime now = Inputs.nowUtc();
            String update = """
                    UPDATE search_interpretation SET terms = :t, terms_model = :tm, embedding = :e,
                        embedding_model = :em, updated_at = :now
                    WHERE query_key = :k
                    """;
            String insert = """
                    INSERT INTO search_interpretation (query_key, terms, terms_model, embedding, embedding_model, updated_at)
                    VALUES (:k, :t, :tm, :e, :em, :now)
                    """;
            if (bind(jdbc.sql(update), key, terms, value, vector, now).update() > 0) {
                return;
            }
            try {
                bind(jdbc.sql(insert), key, terms, value, vector, now).update();
            } catch (DuplicateKeyException e) {
                bind(jdbc.sql(update), key, terms, value, vector, now).update();
            }
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("Saving a search interpretation failed ({})", e.getClass().getSimpleName());
        }
    }

    private static JdbcClient.StatementSpec bind(JdbcClient.StatementSpec spec, String key, String terms, Stored value,
                                                 byte[] vector, LocalDateTime now) {
        return spec.param("k", key)
                .param("t", terms, Types.VARCHAR)
                .param("tm", value.termsModel(), Types.VARCHAR)
                .param("e", vector, Types.BLOB)
                .param("em", value.embeddingModel(), Types.VARCHAR)
                .param("now", now);
    }

    private List<String> parseTerms(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            List<String> terms = json.readValue(raw, new TypeReference<List<String>>() { });
            return terms == null ? null : List.copyOf(terms);
        } catch (JsonProcessingException | NullPointerException e) {
            return null; // Unreadable: asked again.
        }
    }

    private static <T> T join(CompletableFuture<T> future) {
        try {
            return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException | TimeoutException e) {
            return null;
        }
    }

    private Cached cached(String key) {
        synchronized (cache) {
            Cached hit = cache.get(key);
            return hit != null && hit.expiresAt() > System.currentTimeMillis() ? hit : null;
        }
    }

    private void remember(String key, Interpretation value, long ttlMillis) {
        synchronized (cache) {
            cache.put(key, new Cached(value, System.currentTimeMillis() + ttlMillis));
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
}
