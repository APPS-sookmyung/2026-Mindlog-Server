package com.apps.mindlog.report;

import com.apps.mindlog.global.security.AccountAccess;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(path = "/api/reports", version = "1")
@SecurityRequirement(name = "bearerAuth")
public class ComputedReportController {
    private final AccountAccess accounts;
    private final ReportBatchService service;

    public ComputedReportController(AccountAccess accounts, ReportBatchService service) {
        this.accounts = accounts;
        this.service = service;
    }

    @GetMapping("/distortion-stats")
    public ReportBatchService.Computed distortions() {
        return service.latest(accounts.current().id(), "distortion_stats");
    }

    @GetMapping("/situation-comparisons")
    public ReportBatchService.Computed situations() {
        return service.latest(accounts.current().id(), "situation_comparison");
    }

    @GetMapping("/growth")
    public ReportBatchService.Computed growth() {
        return service.latest(accounts.current().id(), "growth");
    }
}
