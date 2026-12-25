package com.agenttrust.web;

import com.agenttrust.directory.ManifestService;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
record AgentApi(ManifestService manifests) {
    @GetMapping("/v1/query/agents")
    List<ManifestService.Agent> agents() {
        return manifests.agents();
    }
}
