package com.lifeledger.notification.inbox;

import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Service
@RequiredArgsConstructor
class NotificationInbox {

    static final int PAGE_SIZE = 50;
    private static final String LIST = "SELECT id, ledger_id, budget_id, month_key, category_id, threshold, "
            + "spent, limit_amount, created_at, read_at FROM notification WHERE owner_id = ?";

    private final JdbcTemplate jdbc;

    @Transactional
    public void receive(BudgetThresholdEvent event) {
        // The unique trigger ID makes a redelivery after the transaction commits harmless.
        jdbc.update("INSERT INTO notification (trigger_id, owner_id, ledger_id, budget_id, month_key, category_id, "
                        + "threshold, spent, limit_amount, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE trigger_id = trigger_id",
                event.getTriggerId().toString(), event.getOwnerId(), event.getLedgerId(), event.getBudgetId(),
                event.getMonth(), event.getCategoryId(), event.getThreshold(), event.getSpent(), event.getLimit(),
                event.getEventTime());
    }

    List<Notice> list(long ownerId, Long beforeId) {
        String cursorFilter = beforeId == null ? "" : " AND id < ?";
        Object[] args = beforeId == null ? new Object[]{ownerId, PAGE_SIZE} : new Object[]{ownerId, beforeId, PAGE_SIZE};
        return jdbc.query(LIST + cursorFilter + " ORDER BY id DESC LIMIT ?", (row, index) -> {
            LocalDateTime readAt = row.getObject("read_at", LocalDateTime.class);
            return new Notice(row.getString("id"), row.getString("ledger_id"), row.getString("budget_id"),
                    row.getString("month_key"), row.getString("category_id"), row.getInt("threshold"),
                    row.getBigDecimal("spent").toPlainString(), row.getBigDecimal("limit_amount").toPlainString(),
                    row.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                    readAt == null ? null : readAt.toInstant(ZoneOffset.UTC));
        }, args);
    }

    @Transactional
    public void markRead(long ownerId, long id) {
        int changed = jdbc.update("UPDATE notification SET read_at = UTC_TIMESTAMP(6) "
                + "WHERE owner_id = ? AND id = ? AND read_at IS NULL", ownerId, id);
        if (changed == 0 && !jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM notification "
                + "WHERE owner_id = ? AND id = ?)", Boolean.class, ownerId, id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NOT_FOUND");
        }
    }

    @Value
    static class Notice {
        String id;
        String ledgerId;
        String budgetId;
        String month;
        String categoryId;
        int threshold;
        String spent;
        String limit;
        Instant createdAt;
        Instant readAt;
    }
}
