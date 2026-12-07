package com.lifeledger.analysis.statistics;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Service
@RequiredArgsConstructor
class Reports {

    static final DateTimeFormatter MONTH_FORMAT = DateTimeFormatter.ofPattern("uuuu-MM", Locale.ROOT);

    private final NamedParameterJdbcTemplate jdbc;
    private final Budgets budgets;

    @Transactional(readOnly = true)
    public Overview overview(long ledger, String month) {
        var totals = totals(ledger, List.of(month)).getOrDefault(month, MonthlyTotals.empty(month));
        return new Overview(month, "CNY", totals.income, totals.netExpense, updatedAt(ledger),
                budgets.list(ledger, month));
    }

    @Transactional(readOnly = true)
    public Statistics statistics(long ledger, String month) {
        YearMonth end = YearMonth.parse(month);
        var months = IntStream.rangeClosed(0, 11).mapToObj(index -> end.minusMonths(11 - index).format(MONTH_FORMAT))
                .collect(Collectors.toList());
        var totals = totals(ledger, months);
        var trend = months.stream().map(key -> totals.getOrDefault(key, MonthlyTotals.empty(key)))
                .collect(Collectors.toList());
        var categories = jdbc.query("SELECT category_id, net_expense FROM analysis_category_month "
                        + "WHERE ledger_id = :id AND stat_month = :month AND net_expense <> 0 "
                        + "ORDER BY net_expense DESC, category_id",
                Map.of("id", ledger, "month", month),
                (row, index) -> new CategoryTotal(Long.toString(row.getLong(1)), row.getBigDecimal(2).toPlainString()));
        var latest = trend.get(trend.size() - 1);
        return new Statistics(month, "CNY", latest.income, latest.netExpense, updatedAt(ledger), categories, trend);
    }

    private Map<String, MonthlyTotals> totals(long ledger, List<String> months) {
        return jdbc.query("SELECT stat_month, income, net_expense FROM analysis_month "
                        + "WHERE ledger_id = :id AND stat_month IN (:months)", Map.of("id", ledger, "months", months),
                (row, index) -> new MonthlyTotals(row.getString(1), row.getBigDecimal(2).toPlainString(),
                        row.getBigDecimal(3).toPlainString())).stream()
                .collect(Collectors.toMap(MonthlyTotals::getMonth, totals -> totals));
    }

    private String updatedAt(long ledger) {
        var dates = jdbc.query("SELECT updated_at FROM analysis_ledger WHERE ledger_id = :id AND updated_at IS NOT NULL",
                Map.of("id", ledger), (row, index) -> row.getObject(1, LocalDateTime.class).toInstant(ZoneOffset.UTC));
        return dates.isEmpty() ? null : dates.get(0).toString();
    }

    @Getter
    @AllArgsConstructor
    static final class Overview {
        private final String month;
        private final String currency;
        private final String income;
        private final String netExpense;
        private final String updatedAt;
        private final List<Budgets.BudgetResponse> budgets;
    }

    @Getter
    @AllArgsConstructor
    static final class Statistics {
        private final String month;
        private final String currency;
        private final String income;
        private final String netExpense;
        private final String updatedAt;
        private final List<CategoryTotal> categories;
        private final List<MonthlyTotals> trend;
    }

    @Getter
    @AllArgsConstructor
    static final class MonthlyTotals {
        private final String month;
        private final String income;
        private final String netExpense;

        static MonthlyTotals empty(String month) {
            return new MonthlyTotals(month, "0.00", "0.00");
        }
    }

    @Getter
    @AllArgsConstructor
    static final class CategoryTotal {
        private final String categoryId;
        private final String netExpense;
    }
}
