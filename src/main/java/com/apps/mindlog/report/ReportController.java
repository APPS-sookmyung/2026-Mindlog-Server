package com.apps.mindlog.report;

import com.apps.mindlog.global.error.ErrorType;
import com.apps.mindlog.global.error.exception.ApiException;
import com.apps.mindlog.global.security.AccountAccess;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.YearMonth;

@RestController
@RequestMapping(path = "/api/reports", version = "1")
@SecurityRequirement(name = "bearerAuth")
public class ReportController {
    private final AccountAccess accounts;
    private final ReportQueries queries;
    private final WeeklySummaryCalculator weekly;

    public ReportController(
            AccountAccess accounts, ReportQueries queries, WeeklySummaryCalculator weekly) {
        this.accounts = accounts;
        this.queries = queries;
        this.weekly = weekly;
    }

    @GetMapping("/calendar")
    public ReportQueries.Calendar calendar(@RequestParam String month) {
        YearMonth value;
        try {
            if (!month.matches("[0-9]{4}-[0-9]{2}")) throw new IllegalArgumentException();
            value = YearMonth.parse(month);
            if (value.getYear() < 1) throw new IllegalArgumentException();
        } catch (RuntimeException invalid) {
            throw new ApiException(ErrorType.VALIDATION_ERROR);
        }
        return queries.calendar(accounts.current().id(), value);
    }

    @GetMapping("/logs")
    public ReportQueries.History history(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @RequestParam(required = false) Long situationTypeId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return queries.history(accounts.current().id(), from, to, situationTypeId, page, size);
    }

    @GetMapping("/daily-records")
    public ReportQueries.Daily daily(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return queries.daily(accounts.current().id(), date);
    }

    @GetMapping("/weekly-summary")
    public WeeklySummaryCalculator.Summary weekly() {
        return weekly.calculate(accounts.current().id());
    }
}
