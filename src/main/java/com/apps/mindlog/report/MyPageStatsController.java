package com.apps.mindlog.report;

import com.apps.mindlog.global.security.AccountAccess;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/users/me", version = "1")
@SecurityRequirement(name = "bearerAuth")
public class MyPageStatsController {
    private final AccountAccess accounts;
    private final MyPageStatsCalculator stats;

    public MyPageStatsController(AccountAccess accounts, MyPageStatsCalculator stats) {
        this.accounts = accounts;
        this.stats = stats;
    }

    @GetMapping("/stats")
    public MyPageStatsCalculator.Stats getStats() {
        return stats.calculate(accounts.current().id());
    }
}
