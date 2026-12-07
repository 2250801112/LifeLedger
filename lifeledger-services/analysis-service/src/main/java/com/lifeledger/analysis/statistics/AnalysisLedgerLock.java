package com.lifeledger.analysis.statistics;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@RequiredArgsConstructor
class AnalysisLedgerLock {

    private final JdbcTemplate jdbc;

    void acquire(long ledger) {
        // The projection and budget writes take this same row lock before reading usage or changing triggers.
        jdbc.update("INSERT INTO analysis_ledger (ledger_id) VALUES (?) "
                + "ON DUPLICATE KEY UPDATE ledger_id = ledger_id", ledger);
    }

    void requireProjection(long ledger, long recordOrder) {
        if (recordOrder > 0 && jdbc.queryForObject("SELECT source_order FROM analysis_ledger WHERE ledger_id = ?",
                Long.class, ledger) < recordOrder) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "PROJECTION_INITIALIZING");
        }
    }
}
