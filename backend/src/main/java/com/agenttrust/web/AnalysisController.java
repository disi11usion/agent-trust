package com.agenttrust.web;

import com.agenttrust.analysis.AnalysisService;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@org.springframework.context.annotation.Profile("legacy-test")
@RestController
class AnalysisController {
    private final AnalysisService analysis;

    AnalysisController(AnalysisService analysis) {
        this.analysis = analysis;
    }

    @PostMapping("/api/events/{id}/analysis")
    AnalysisService.Analysis analyze(@CookieValue(OwnerCookie.NAME) String token, @PathVariable UUID id) {
        return analysis.analyze(id, OwnerCookie.owner(token));
    }
}
