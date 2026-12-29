package com.vendorgate.web;

import com.vendorgate.agent.Investigator;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Starts an investigation of a case and shows how far it is. */
@RestController
@RequestMapping("/api/cases/{id}/investigations")
class InvestigationController {
    private final Investigator investigator;

    InvestigationController(Investigator investigator) {
        this.investigator = investigator;
    }

    /** @param run the checks that were on the screen */
    record Start(UUID run, String reviewer) {}

    /** Answers at once. The work goes on by itself, also when the page is closed. */
    @PostMapping
    Map<String, UUID> start(@PathVariable UUID id, @RequestBody Start body) {
        return Map.of("id", investigator.start(id, body.run(), body.reviewer()));
    }

    @GetMapping
    Map<String, Object> list(@PathVariable UUID id) {
        return investigator.list(id);
    }
}
