package com.visitlog.api.ai;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.common.CurrentUser;

@RestController
class AiController {

    private final GeminiClient gemini;
    private final QueryInterpreter interpreter;

    AiController(GeminiClient gemini, QueryInterpreter interpreter) {
        this.gemini = gemini;
        this.interpreter = interpreter;
    }

    @GetMapping("/api/v1/ai/capabilities")
    Map<String, Boolean> capabilities(CurrentUser user) {
        boolean available = gemini.available();
        return Map.of("search", available, "vectorSearch", gemini.embeddingAvailable(), "journalDraft", available);
    }

    /** What the AI added to a search: related terms and whether a query vector was used. */
    @GetMapping("/api/v1/search/interpret")
    Map<String, Object> interpret(CurrentUser user, @RequestParam(name = "q", required = false) String q) {
        String query = QueryInterpreter.normalize(q);
        QueryInterpreter.Interpretation interpretation =
                query == null ? QueryInterpreter.Interpretation.NONE : interpreter.interpret(query);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("terms", interpretation.terms());
        result.put("vector", interpretation.vector() != null);
        return result;
    }
}
