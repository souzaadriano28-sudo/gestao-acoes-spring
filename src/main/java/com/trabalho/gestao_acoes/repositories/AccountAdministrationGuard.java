package com.trabalho.gestao_acoes.repositories;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AccountAdministrationGuard {
    private final JdbcTemplate jdbc;

    public AccountAdministrationGuard(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // The caller holds this database lock for the transaction, across application instances.
    public boolean lock() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select bootstrap_complete from account_administration_guard where id = 1 for update", Boolean.class));
    }

    public boolean isBootstrapComplete() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select bootstrap_complete from account_administration_guard where id = 1", Boolean.class));
    }

    public void markBootstrapComplete() {
        jdbc.update("update account_administration_guard set bootstrap_complete = true where id = 1");
    }
}
