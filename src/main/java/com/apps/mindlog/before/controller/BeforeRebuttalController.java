package com.apps.mindlog.before.controller;

import com.apps.mindlog.before.dto.request.BeforeRebuttalRequest;
import com.apps.mindlog.before.dto.response.BeforeRebuttalResponse;
import com.apps.mindlog.before.service.BeforeRebuttalService;
import com.apps.mindlog.global.idempotency.IdempotencyKeyFilter;
import com.apps.mindlog.global.idempotency.IdempotencyResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(path = "/api/before-rebuttals", version = "1")
@SecurityRequirement(name = "bearerAuth")
public class BeforeRebuttalController {
    private final BeforeRebuttalService service;
    public BeforeRebuttalController(BeforeRebuttalService service) { this.service = service; }
    @PostMapping
    public ResponseEntity<String> request(@Valid @RequestBody BeforeRebuttalRequest body,
            HttpServletRequest request) {
        return IdempotencyResponses.response(service.request(IdempotencyKeyFilter.requireKey(request), body));
    }
    @GetMapping("/{jobId}")
    public BeforeRebuttalResponse.Poll poll(@PathVariable UUID jobId,
            @RequestParam long inputVersion) {
        return service.poll(jobId, inputVersion);
    }
}
