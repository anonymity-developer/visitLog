package com.visitlog.api.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.net.URI;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class GeminiClientTest {

    private static final URI NOWHERE = URI.create("http://127.0.0.1:9/never");

    private final ObjectMapper json = new ObjectMapper();

    private JsonNode response(String status, String outputText) {
        return json.valueToTree(Map.of("status", status, "steps", List.of(
                Map.of("type", "thought", "signature", "synthetic"),
                Map.of("type", "model_output", "content", List.of(Map.of("type", "text", "text", outputText))))));
    }

    private GeminiClient client(boolean enabled, String key, boolean embeddings) {
        return new GeminiClient(json, enabled, key, "m", NOWHERE, embeddings, "gemini-embedding-2", NOWHERE);
    }

    @Test
    void parsesTagsAndDescriptionFromModelOutputStep() throws Exception {
        var index = GeminiClient.parseIndex(json, response("completed",
                "{\"tags\": [\"햄버거\", \" Burger \", \"햄버거\", 3, \"\", \"" + "가".repeat(21) + "\"],"
                        + " \"description\": \"수제버거\\n가게\"}"));
        assertThat(index.tags()).containsExactly("햄버거", "burger");
        assertThat(index.description()).isEqualTo("수제버거 가게");
        assertThat(GeminiClient.parseIndex(json, response("completed", "{\"tags\": []}")).description()).isEmpty();
    }

    @Test
    void tagsAndTermsAreCapped() throws Exception {
        String many = json.writeValueAsString(Map.of("tags", List.of("a", "b", "c", "d", "e", "f", "g", "h", "i", "j",
                "k", "l"), "description", ""));
        assertThat(GeminiClient.parseIndex(json, response("completed", many)).tags()).hasSize(GeminiClient.TAGS_MAX);
    }

    @Test
    void concatenatesSplitTextPartsAndStripsCodeFences() throws Exception {
        JsonNode split = json.valueToTree(Map.of("status", "completed", "steps", List.of(
                Map.of("type", "model_output", "content", List.of(
                        Map.of("type", "text", "text", "```json\n{\"tags\": [\"카"),
                        Map.of("type", "text", "text", "페\"], \"description\": \"\"}\n```"))))));
        assertThat(GeminiClient.parseIndex(json, split).tags()).containsExactly("카페");
    }

    @Test
    void nonCompletedOrBrokenResponsesAreProviderFailures() {
        assertThatThrownBy(() -> GeminiClient.parseIndex(json, response("incomplete", "{\"tags\": [\"바다\"]}")))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> GeminiClient.parseIndex(json, response("completed", "{\"tags\": [\"바")))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> GeminiClient.parseIndex(json, response("completed", "[\"바다\"]")))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> GeminiClient.parseIndex(json, response("completed", "{\"other\": 1}")))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> GeminiClient.parseIndex(json, json.valueToTree(Map.of("status", "completed"))))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> GeminiClient.parseIndex(json, null)).isInstanceOf(AiUnavailableException.class);
    }

    @Test
    void embeddingsAreScaledToUnitLengthAndBrokenOnesRejected() throws Exception {
        float[] vector = GeminiClient.parseEmbedding(json.readTree("{\"embedding\": {\"values\": [3, 4]}}"));
        assertThat(vector[0]).isCloseTo(0.6f, within(1e-6f));
        assertThat(vector[1]).isCloseTo(0.8f, within(1e-6f));
        assertThat(Vectors.cosine(vector, Vectors.fromBytes(Vectors.toBytes(vector)))).isCloseTo(1.0, within(1e-6));
        assertThat(Vectors.cosine(vector, new float[] {1, 0, 0})).isEqualTo(-1);
        for (String broken : List.of("{}", "{\"embedding\": {\"values\": []}}", "{\"embedding\": {\"values\": [0, 0]}}",
                "{\"embedding\": {\"values\": [\"x\"]}}")) {
            assertThatThrownBy(() -> GeminiClient.parseEmbedding(json.readTree(broken)))
                    .isInstanceOf(AiUnavailableException.class);
        }
        assertThat(Vectors.fromBytes(new byte[] {1, 2, 3})).isNull();
    }

    @Test
    void journalIsTrimmedToContractLimits() throws Exception {
        String title = "가".repeat(60);
        String body = "\u0007" + "나".repeat(1200);
        var draft = GeminiClient.parseJournal(json, response("completed",
                json.writeValueAsString(Map.of("title", title + "\n", "body", body)))).orElseThrow();
        assertThat(draft.title()).hasSize(GeminiClient.TITLE_MAX);
        assertThat(draft.body()).hasSize(GeminiClient.BODY_MAX).doesNotContain("\u0007");
        assertThat(GeminiClient.parseJournal(json, response("completed", "{\"title\": \" \", \"body\": \"x\"}")))
                .isEmpty();
        assertThat(GeminiClient.truncate("ab😀", 3)).isEqualTo("ab");
    }

    @Test
    void unavailableWithoutKeyOrWhenDisabled() {
        assertThat(client(true, " ", true).available()).isFalse();
        assertThat(client(false, "k", true).available()).isFalse();
        assertThat(client(true, "k", true).available()).isTrue();
        assertThat(client(true, "k", true).embeddingAvailable()).isTrue();
        assertThat(client(true, "k", false).embeddingAvailable()).isFalse();
        assertThat(client(false, "k", true).embeddingAvailable()).isFalse();
        assertThatThrownBy(() -> client(false, "k", true).expandQuery("카페"))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> client(true, "k", false).embed("카페", true))
                .isInstanceOf(AiUnavailableException.class);
    }

    @Test
    void interpreterAddsNothingWhenAiIsOffAndRejectsLongQueries() {
        var interpreter = new QueryInterpreter(client(false, "", true), null, json);
        assertThat(interpreter.interpret("부산")).isSameAs(QueryInterpreter.Interpretation.NONE);
        assertThat(QueryInterpreter.normalize("  카페  ")).isEqualTo("카페");
        assertThat(QueryInterpreter.normalize("   ")).isNull();
        assertThatThrownBy(() -> QueryInterpreter.normalize("가".repeat(51)))
                .isInstanceOf(com.visitlog.api.common.ApiException.class);
        interpreter.shutdown();
    }

    @Test
    void searchDocumentLeavesOutEmptyParts() {
        assertThat(VisitTagging.document("합성 식당", new GeminiClient.VisitIndex(List.of("피자", "양식"), "")))
                .isEqualTo("장소: 합성 식당\n태그: 피자, 양식");
        assertThat(VisitTagging.document(null, new GeminiClient.VisitIndex(List.of(), "해변 산책")))
                .isEqualTo("설명: 해변 산책");
    }
}
