package com.visitlog.api.ai;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.visitlog.api.ai.VisitKeywordService.KeywordsRequest;
import com.visitlog.api.common.CurrentUser;
import com.visitlog.api.visit.VisitDto;

@RestController
class AiController {

    private final GeminiClient gemini;
    private final QueryInterpreter interpreter;
    private final VisitKeywordService keywords;

    AiController(GeminiClient gemini, QueryInterpreter interpreter, VisitKeywordService keywords) {
        this.gemini = gemini;
        this.interpreter = interpreter;
        this.keywords = keywords;
    }

    @GetMapping("/api/v1/ai/capabilities")
    Map<String, Boolean> capabilities(CurrentUser user) {
        boolean available = gemini.available();
        return Map.of("keywords", available, "journalDraft", available);
    }

    @GetMapping("/api/v1/search/interpret")
    Map<String, List<String>> interpret(CurrentUser user, @RequestParam(name = "q", required = false) String q) {
        String query = QueryInterpreter.normalize(q);
        return Map.of("keywords", query == null ? List.of() : interpreter.interpret(query));
    }

    @PutMapping("/api/v1/visits/{visitId}/keywords")
    VisitDto replace(CurrentUser user, @PathVariable("visitId") long visitId, @RequestBody KeywordsRequest request) {
        return keywords.replace(user, visitId, request);
    }

    @PostMapping("/api/v1/visits/{visitId}/keywords/retag")
    ResponseEntity<VisitDto> retag(CurrentUser user, @PathVariable("visitId") long visitId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(keywords.retag(user, visitId));
    }
}
