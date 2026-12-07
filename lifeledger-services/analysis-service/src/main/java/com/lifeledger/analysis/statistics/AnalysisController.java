package com.lifeledger.analysis.statistics;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/v1/ledgers/{ledgerId}")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class AnalysisController {

    private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern MONTH = Pattern.compile("(?:[0-9]{4}|\\+10000)-(?:0[1-9]|1[0-2])");
    private static final Pattern LIMIT = Pattern.compile("[0-9]{1,16}(\\.[0-9]{1,2})?");
    private static final ZoneId LEDGER_ZONE = ZoneId.of("Asia/Shanghai");

    private final LedgerAccess access;
    private final Reports reports;
    private final Budgets budgets;

    @GetMapping("/overview")
    Reports.Overview overview(@AuthenticationPrincipal Jwt jwt, @PathVariable String ledgerId,
                              @RequestParam(required = false) String month) {
        long ledger = id(ledgerId);
        String period = requestedMonth(month);
        access.requireOwner(jwt, ledger);
        return reports.overview(ledger, period);
    }

    @GetMapping("/statistics")
    Reports.Statistics statistics(@AuthenticationPrincipal Jwt jwt, @PathVariable String ledgerId,
                                  @RequestParam(required = false) String month) {
        long ledger = id(ledgerId);
        String period = requestedMonth(month);
        access.requireOwner(jwt, ledger);
        return reports.statistics(ledger, period);
    }

    @GetMapping("/budgets")
    List<Budgets.BudgetResponse> budgets(@AuthenticationPrincipal Jwt jwt, @PathVariable String ledgerId,
                                         @RequestParam(required = false) String month) {
        long ledger = id(ledgerId);
        String period = requestedMonth(month);
        access.requireOwner(jwt, ledger);
        return budgets.list(ledger, period);
    }

    @PostMapping(path = "/budgets", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Budgets.BudgetResponse create(@AuthenticationPrincipal Jwt jwt, @PathVariable String ledgerId,
                                  @RequestBody BudgetRequest request) {
        long ledger = id(ledgerId);
        long recordOrder = access.recordOrder(jwt, ledger);
        if (request.scope > 0) {
            access.requireExpenseCategory(jwt, ledger, request.scope);
        }
        return budgets.create(Long.parseLong(jwt.getSubject()), ledger, recordOrder,
                request.month, request.scope, request.limit);
    }

    @PutMapping(path = "/budgets/{budgetId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    Budgets.BudgetResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable String ledgerId,
                                  @PathVariable String budgetId, @RequestBody BudgetRequest request) {
        long ledger = id(ledgerId);
        long budget = id(budgetId);
        long recordOrder = access.recordOrder(jwt, ledger);
        return budgets.update(ledger, budget, recordOrder, request.month, request.scope, request.limit);
    }

    private static String requestedMonth(String value) {
        return value == null ? YearMonth.now(LEDGER_ZONE).format(Reports.MONTH_FORMAT) : validMonth(value);
    }

    private static String validMonth(String value) {
        if (!MONTH.matcher(value).matches()) {
            throw invalid();
        }
        return value;
    }

    private static long id(String value) {
        if (!ID.matcher(value).matches()) {
            throw invalid();
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException overflow) {
            throw invalid();
        }
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    static final class BudgetRequest {
        private final String month;
        private final long scope;
        private final BigDecimal limit;

        @JsonCreator
        BudgetRequest(@JsonProperty("month") JsonNode month, @JsonProperty("categoryId") JsonNode category,
                      @JsonProperty("limit") JsonNode limit) {
            this.month = validMonth(text(month));
            this.scope = category == null || category.isNull() ? 0 : id(text(category));
            String amount = text(limit);
            if (!LIMIT.matcher(amount).matches()) {
                throw invalid();
            }
            this.limit = new BigDecimal(amount).setScale(2);
            if (this.limit.signum() <= 0) {
                throw invalid();
            }
        }

        private static String text(JsonNode node) {
            if (node == null || !node.isTextual()) {
                throw invalid();
            }
            return node.textValue();
        }
    }
}
