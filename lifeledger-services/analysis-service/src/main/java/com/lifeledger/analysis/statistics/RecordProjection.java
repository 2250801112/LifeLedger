package com.lifeledger.analysis.statistics;

import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
class RecordProjection {

    private final JdbcTemplate jdbc;
    private final AnalysisLedgerLock ledgerLock;
    private final Budgets budgets;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void apply(RecordEvent event, long dispatchOrder) {
        ledgerLock.acquire(event.ledgerId);
        List<Version> previous = jdbc.query("SELECT ledger_id, aggregate_version, stat_month, category_id, "
                        + "income, net_expense FROM analysis_projection WHERE record_id = ?",
                (row, index) -> new Version(row.getLong("ledger_id"), row.getLong("aggregate_version"),
                        new Contribution(row.getString("stat_month"), row.getObject("category_id", Long.class),
                                row.getBigDecimal("income"), row.getBigDecimal("net_expense"))), event.recordId);
        if (!previous.isEmpty() && previous.get(0).ledgerId != event.ledgerId) {
            throw new IllegalArgumentException("Transaction ledger cannot change");
        }
        if ((!previous.isEmpty() && previous.get(0).version >= event.version)
                || jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM analysis_processed_event WHERE event_id = ?)",
                        Boolean.class, event.id)) {
            jdbc.update("UPDATE analysis_ledger SET source_order = GREATEST(source_order, ?) WHERE ledger_id = ?",
                    dispatchOrder, event.ledgerId);
            return;
        }
        Set<String> changedMonths = new LinkedHashSet<>();
        if (!previous.isEmpty()) {
            accumulate(event.ledgerId, previous.get(0).contribution, BigDecimal.ONE.negate(), changedMonths);
        }
        accumulate(event.ledgerId, event.contribution, BigDecimal.ONE, changedMonths);
        store(event);
        jdbc.update("INSERT INTO analysis_processed_event (event_id) VALUES (?)", event.id);
        jdbc.update("UPDATE analysis_ledger SET updated_at = UTC_TIMESTAMP(6), "
                        + "source_order = GREATEST(source_order, ?) WHERE ledger_id = ?", dispatchOrder, event.ledgerId);
        for (String month : changedMonths) {
            budgets.evaluate(event.ledgerId, month);
        }
    }

    private void accumulate(long ledger, Contribution value, BigDecimal sign, Set<String> changedMonths) {
        if (value.month == null) {
            return;
        }
        BigDecimal income = value.income.multiply(sign);
        BigDecimal expense = value.netExpense.multiply(sign);
        jdbc.update("INSERT INTO analysis_month (ledger_id, stat_month, income, net_expense) VALUES (?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE income = income + ?, net_expense = net_expense + ?",
                ledger, value.month, income, expense, income, expense);
        if (value.categoryId != null) {
            jdbc.update("INSERT INTO analysis_category_month (ledger_id, stat_month, category_id, net_expense) "
                            + "VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE net_expense = net_expense + ?",
                    ledger, value.month, value.categoryId, expense, expense);
            changedMonths.add(value.month);
        }
    }

    private void store(RecordEvent event) {
        Contribution value = event.contribution;
        jdbc.update("INSERT INTO analysis_projection (record_id, ledger_id, aggregate_version, stat_month, category_id, "
                        + "income, net_expense, deleted) VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE aggregate_version = ?, stat_month = ?, category_id = ?, "
                        + "income = ?, net_expense = ?, deleted = ?",
                event.recordId, event.ledgerId, event.version, value.month, value.categoryId, value.income,
                value.netExpense, event.deleted, event.version, value.month, value.categoryId, value.income,
                value.netExpense, event.deleted);
    }

    @AllArgsConstructor
    private static final class Version {
        final long ledgerId;
        final long version;
        final Contribution contribution;
    }
}
