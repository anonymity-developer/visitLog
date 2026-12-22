package com.visitlog.api.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class GeminiClientTest {

    private final ObjectMapper json = new ObjectMapper();

    private JsonNode response(String status, String outputText) {
        return json.valueToTree(Map.of("status", status, "steps", List.of(
                Map.of("type", "thought", "signature", "synthetic"),
                Map.of("type", "model_output", "content", List.of(Map.of("type", "text", "text", outputText))))));
    }

    @Test
    void parsesKeywordsFromModelOutputStep() throws Exception {
        assertThat(GeminiClient.parseKeywords(json, response("completed", "{\"keywords\": [\"sea\", \"nature\"]}")))
                .containsExactly(Keyword.SEA, Keyword.NATURE);
        assertThat(GeminiClient.parseKeywords(json, response("completed", "{\"keywords\": []}"))).isEmpty();
    }

    @Test
    void concatenatesSplitTextPartsAndStripsCodeFences() throws Exception {
        JsonNode split = json.valueToTree(Map.of("status", "completed", "steps", List.of(
                Map.of("type", "model_output", "content", List.of(
                        Map.of("type", "text", "text", "```json\n{\"keywords\": [\"ca"),
                        Map.of("type", "text", "text", "fe\"]}\n```"))))));
        assertThat(GeminiClient.parseKeywords(json, split)).containsExactly(Keyword.CAFE);
    }

    @Test
    void dropsUnknownCodesAndDuplicatesAndCapsAtThree() throws Exception {
        assertThat(GeminiClient.parseKeywords(json, response("completed",
                "{\"keywords\": [\"spaceship\", \"CAFE\", \"cafe\", 3, \"sea\", \"pet\", \"bar\"]}")))
                .containsExactly(Keyword.CAFE, Keyword.SEA, Keyword.PET);
    }

    @Test
    void nonCompletedOrBrokenResponsesAreProviderFailures() {
        assertThatThrownBy(() -> GeminiClient.parseKeywords(json, response("incomplete", "{\"keywords\": [\"sea\"]}")))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> GeminiClient.parseKeywords(json, response("completed", "{\"keywords\": [\"se")))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> GeminiClient.parseKeywords(json, response("completed", "[\"sea\"]")))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> GeminiClient.parseKeywords(json, response("completed", "{\"other\": 1}")))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> GeminiClient.parseKeywords(json, json.valueToTree(Map.of("status", "completed"))))
                .isInstanceOf(AiUnavailableException.class);
        assertThatThrownBy(() -> GeminiClient.parseKeywords(json, null)).isInstanceOf(AiUnavailableException.class);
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
        URI endpoint = URI.create("http://127.0.0.1:9/never");
        assertThat(new GeminiClient(json, true, " ", "m", endpoint).available()).isFalse();
        assertThat(new GeminiClient(json, false, "k", "m", endpoint).available()).isFalse();
        assertThat(new GeminiClient(json, true, "k", "m", endpoint).available()).isTrue();
        assertThatThrownBy(() -> new GeminiClient(json, false, "k", "m", endpoint).classifyQuery("카페"))
                .isInstanceOf(AiUnavailableException.class);
    }

    @Test
    void dictionaryMatchesLabelsSynonymsAndWholeWordSingleCharacters() {
        assertThat(QueryInterpreter.dictionary("카페")).containsExactly("cafe");
        assertThat(QueryInterpreter.dictionary("부산")).isEmpty();
        assertThat(QueryInterpreter.dictionary("바다")).containsExactly("sea");
        assertThat(QueryInterpreter.dictionary("부산 산")).containsExactly("mountain");
        assertThat(QueryInterpreter.dictionary("seattle category")).isEmpty();
        assertThat(QueryInterpreter.dictionary("Coffee in Seattle")).containsExactly("cafe");
        assertThat(QueryInterpreter.dictionary("Coffee and BEACH")).containsExactly("cafe", "sea");
        assertThat(QueryInterpreter.dictionary("해운대 해수욕장 맛집")).containsExactly("restaurant", "sea");
    }

    @Test
    void interpreterFallsBackToNothingWhenAiIsOffAndRejectsLongQueries() {
        var interpreter = new QueryInterpreter(new GeminiClient(json, false, "", "m", URI.create("http://127.0.0.1:9/")));
        assertThat(interpreter.interpret("부산")).isEmpty();
        assertThat(QueryInterpreter.normalize("  카페  ")).isEqualTo("카페");
        assertThat(QueryInterpreter.normalize("   ")).isNull();
        assertThatThrownBy(() -> QueryInterpreter.normalize("가".repeat(51)))
                .isInstanceOf(com.visitlog.api.common.ApiException.class);
    }
}
