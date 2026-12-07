package com.lifeledger.analysis.statistics;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
class Budgets {

    private static final String MONTH_BUDGETS = "SELECT b.id, b.owner_id, b.stat_month, b.scope_key, b.amount_limit, "
            + "COALESCE(CASE WHEN b.scope_key = 0 THEN m.net_expense ELSE c.net_expense END, 0.00) AS spent "
            + "FROM analysis_budget b LEFT JOIN analysis_month m "
            + "ON m.ledger_id = b.ledger_id AND m.stat_month = b.stat_month "
            + "LEFT JOIN analysis_category_month c ON c.ledger_id = b.ledger_id "
            + "AND c.stat_month = b.stat_month AND c.category_id = b.scope_key "
            + "WHERE b.ledger_id = ? AND b.stat_month = ? ORDER BY b.scope_key";
    private static final List<Integer> THRESHOLDS = List.of(80, 100);
    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private final JdbcTemplate jdbc;
    private final AnalysisLedgerLock ledgerLock;
    private final ObjectMapper json;

    List<BudgetResponse> list(long ledger, String month) {
        return entries(ledger, month).stream().map(BudgetEntry::response).collect(Collectors.toList());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BudgetResponse create(long owner, long ledger, long recordOrder, String month, long scope, BigDecimal limit) {
        ledgerLock.acquire(ledger);
        ledgerLock.requireProjection(ledger, recordOrder);
        if (entries(ledger, month).stream().anyMatch(budget -> budget.scope == scope)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "BUDGET_EXISTS");
        }
        jdbc.update("INSERT INTO analysis_budget (owner_id, ledger_id, stat_month, scope_key, amount_limit) "
                + "VALUES (?, ?, ?, ?, ?)", owner, ledger, month, scope, limit);
        BudgetEntry budget = entries(ledger, month).stream().filter(entry -> entry.scope == scope).findFirst().orElseThrow();
        evaluateBudget(ledger, budget);
        return budget.response();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public BudgetResponse update(long ledger, long id, long recordOrder, String month, long scope, BigDecimal limit) {
        ledgerLock.acquire(ledger);
        ledgerLock.requireProjection(ledger, recordOrder);
        var keys = jdbc.query("SELECT stat_month, scope_key FROM analysis_budget WHERE ledger_id = ? AND id = ?",
                (row, index) -> new BudgetKey(row.getString(1), row.getLong(2)), ledger, id);
        if (keys.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NOT_FOUND");
        }
        BudgetKey key = keys.get(0);
        if (!key.month.equals(month) || key.scope != scope) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
        }
        jdbc.update("UPDATE analysis_budget SET amount_limit = ? WHERE id = ?", limit, id);
        BudgetEntry budget = entries(ledger, month).stream().filter(entry -> entry.id == id).findFirst().orElseThrow();
        evaluateBudget(ledger, budget);
        return budget.response();
    }

    void evaluate(long ledger, String month) {
        for (BudgetEntry budget : entries(ledger, month)) {
            evaluateBudget(ledger, budget);
        }
    }

    private List<BudgetEntry> entries(long ledger, String month) {
        return jdbc.query(MONTH_BUDGETS,
                (row, index) -> new BudgetEntry(row.getLong("id"), row.getLong("owner_id"),
                        row.getString("stat_month"), row.getLong("scope_key"),
                        row.getBigDecimal("amount_limit"), row.getBigDecimal("spent")), ledger, month);
    }

    private void evaluateBudget(long ledger, BudgetEntry budget) {
        List<Integer> triggered = jdbc.queryForList(
                "SELECT threshold_percent FROM analysis_budget_trigger WHERE budget_id = ?", Integer.class, budget.id);
        BigDecimal scaledSpent = budget.spent.multiply(ONE_HUNDRED);
        for (int threshold : THRESHOLDS) {
            if (!triggered.contains(threshold)
                    && scaledSpent.compareTo(budget.limit.multiply(BigDecimal.valueOf(threshold))) >= 0) {
                enqueue(ledger, budget, threshold);
            }
        }
    }

    private void enqueue(long ledger, BudgetEntry budget, int threshold) {
        String trigger = UUID.randomUUID().toString();
        var payload = json.createObjectNode().put("eventVersion", 1).put("triggerId", trigger)
                .put("ownerId", Long.toString(budget.owner))
                .put("ledgerId", Long.toString(ledger))
                .put("budgetId", Long.toString(budget.id))
                .put("month", budget.month)
                .put("categoryId", budget.scope == 0 ? null : Long.toString(budget.scope))
                .put("threshold", threshold)
                .put("spent", budget.spent.toPlainString())
                .put("limit", budget.limit.toPlainString())
                .put("eventTime", Instant.now().toString());
        jdbc.update("INSERT INTO analysis_budget_trigger (id, budget_id, threshold_percent) VALUES (?, ?, ?)",
                trigger, budget.id, threshold);
        jdbc.update("INSERT INTO analysis_alert_outbox (trigger_id, payload) VALUES (?, ?)", trigger, payload.toString());
    }

    @AllArgsConstructor
    private static final class BudgetKey {
        final String month;
        final long scope;
    }

    @AllArgsConstructor
    private static final class BudgetEntry {
        final long id;
        final long owner;
        final String month;
        final long scope;
        final BigDecimal limit;
        final BigDecimal spent;

        BudgetResponse response() {
            return new BudgetResponse(Long.toString(id), month, scope == 0 ? null : Long.toString(scope),
                    limit.toPlainString(), spent.toPlainString());
        }
    }

    @Getter
    @AllArgsConstructor
    static final class BudgetResponse {
        private final String id;
        private final String month;
        private final String categoryId;
        private final String limit;
        private final String spent;
    }
}
