package com.apps.mindlog.user.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountWithdrawalService {
    private final JdbcTemplate jdbc;

    public AccountWithdrawalService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /**
     * The account row is the serialization point shared with AI, report and push workers.
     * Deleting it cascades through all user-owned rows in the ERD in this transaction.
     *
     * A missing row is an already completed delete for requests that were authenticated
     * before a concurrent duplicate request removed the account.
     */
    @Transactional
    public void withdraw(long userId) {
        ResultSetExtractor<Boolean> accountExists = rs -> rs.next();
        Boolean exists = jdbc.query("SELECT id FROM users WHERE id=? FOR UPDATE", accountExists, userId);
        if (!Boolean.TRUE.equals(exists)) return;
        jdbc.update("DELETE FROM users WHERE id=?", userId);
    }
}
