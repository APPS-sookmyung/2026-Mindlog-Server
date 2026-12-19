package com.apps.mindlog.user.controller;

import com.apps.mindlog.user.dto.AgreementRequest;
import com.apps.mindlog.user.dto.AgreementResponse;
import com.apps.mindlog.user.service.AgreementService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/users/me/agreements", version = "1")
public class AgreementController {
    private final AgreementService agreements;

    public AgreementController(AgreementService agreements) { this.agreements = agreements; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AgreementResponse record(@Valid @RequestBody AgreementRequest request) {
        return agreements.record(request);
    }
}
