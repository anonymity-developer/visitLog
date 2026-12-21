package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.sun.net.httpserver.HttpServer;

class ImageHintFlowTest extends ApiTestSupport {
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final AtomicReference<String> REQUEST = new AtomicReference<>();
    private static final HttpServer SERVER = server();

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("visitlog.image.enabled", () -> true);
        registry.add("visitlog.image.openai-api-key", () -> "synthetic-key");
        registry.add("visitlog.image.endpoint", () -> "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/responses");
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @Test
    void onlySendsOptedInThumbnailsAndPublishesWithOwnedDraft() throws Exception {
        var sample = jpegs("private-file-name", 1)[0];
        upload(USER_A, "metadata-only", sample);
        assertThat(CALLS.get()).isZero();
        var receipt = json(mvc.perform(multipart("/api/v1/uploads").file(sample)
                .param("imageAnalysis", "true").header("X-User-Id", USER_A).header("Idempotency-Key", "image-hint"))
                .andExpect(status().isAccepted()));
        uploadRaw(USER_A, "image-hint", sample).andExpect(status().isConflict());

        analysisProcessor.process(analysisJobs.claim().orElseThrow());
        assertThat(CALLS.get()).isOne();
        var request = objectMapper.readTree(REQUEST.get());
        assertThat(request.path("store").asBoolean(true)).isFalse();
        assertThat(request.at("/input/0/content/1/image_url").asText()).startsWith("data:image/jpeg;base64,");
        assertThat(REQUEST.get()).doesNotContain("private-file-name");

        long batch = receipt.path("batchId").asLong();
        var drafts = json(getAs(USER_A, "/api/v1/uploads/" + batch + "/drafts").andExpect(status().isOk()));
        String hints = "/api/v1/drafts/" + drafts.get(0).path("id").asLong() + "/image-hints";
        var result = json(getAs(USER_A, hints).andExpect(status().isOk()));
        assertThat(result.at("/0/name").asText()).isEqualTo("합성 카페");
        getAs(USER_B, hints).andExpect(status().isNotFound());
    }

    private static HttpServer server() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/responses", exchange -> {
                try (exchange) {
                    CALLS.incrementAndGet();
                    REQUEST.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    var body = """
                            {"status":"completed","output":[{"content":[{"type":"output_text",
                            "text":"{\\"name\\":\\"합성 카페\\",\\"category\\":\\"cafe\\"}"}]}]}
                            """.getBytes(StandardCharsets.UTF_8);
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
