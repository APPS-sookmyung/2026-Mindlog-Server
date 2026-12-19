package com.apps.mindlog.user.controller;

import com.apps.mindlog.user.service.AccountWithdrawalService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/users/me", version = "1")
public class AccountWithdrawalController {
    private final AccountWithdrawalService withdrawals;

    public AccountWithdrawalController(AccountWithdrawalService withdrawals) {
        this.withdrawals = withdrawals;
    }

    @DeleteMapping
    public ResponseEntity<Void> withdraw(Authentication authentication) {
        long userId = ((Number) authentication.getPrincipal()).longValue();
        withdrawals.withdraw(userId);
        return ResponseEntity.noContent().build();
    }
}
