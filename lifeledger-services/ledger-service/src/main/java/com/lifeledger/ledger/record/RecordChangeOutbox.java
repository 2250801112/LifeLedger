package com.lifeledger.ledger.record;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Component
@RequiredArgsConstructor
class RecordChangeOutbox {

    static final String EVENT_TYPE = "ledger.transaction.changed";

    private static final DateTimeFormatter STAT_MONTH = DateTimeFormatter.ofPattern("uuuu-MM", Locale.ROOT);

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    /** Serializes event order with ledger commits before taking other write locks. */
    void lockLedger(long ledger) {
        jdbc.queryForObject("SELECT id FROM ledger_book WHERE id = ? FOR UPDATE", Long.class, ledger);
    }

    /** Appends the new record state or its next-version tombstone in the caller's transaction. */
    void append(LedgerRecord record, LedgerRecord original, boolean deleted) {
        LedgerSettings ledger = jdbc.queryForObject("SELECT currency, time_zone FROM ledger_book WHERE id = ?",
                (row, index) -> new LedgerSettings(row.getString("currency"), ZoneId.of(row.getString("time_zone"))),
                record.getLedgerId());
        String eventId = UUID.randomUUID().toString();
        String recordId = record.getId().toString();
        long version = (long) record.getVersion() + (deleted ? 1 : 0);
        Instant occurredAt = record.getOccurredAt().toInstant(ZoneOffset.UTC);

        var event = json.createObjectNode()
                .put("eventId", eventId)
                .put("eventType", EVENT_TYPE)
                .put("eventVersion", 1)
                .put("aggregateId", recordId)
                .put("aggregateVersion", version)
                .put("eventTime", Instant.now().toString());
        var snapshot = event.putObject("snapshot")
                .put("recordId", recordId)
                .put("ledgerId", Long.toString(record.getLedgerId()))
                .put("type", record.getType().name())
                .put("amount", record.getAmount().toPlainString())
                .put("currency", ledger.currency)
                .put("accountId", Long.toString(record.getAccountId()))
                .put("toAccountId", Objects.toString(record.getToAccountId(), null))
                .put("categoryId", Objects.toString(record.getCategoryId(), null))
                .put("occurredAt", occurredAt.toString())
                .put("statMonth", STAT_MONTH.format(occurredAt.atZone(ledger.timeZone)))
                .put("deleted", deleted);
        if (original != null) {
            Instant originalOccurredAt = original.getOccurredAt().toInstant(ZoneOffset.UTC);
            snapshot.put("originalRecordId", original.getId().toString())
                    .put("originalCategoryId", original.getCategoryId().toString())
                    .put("originalStatMonth", STAT_MONTH.format(originalOccurredAt.atZone(ledger.timeZone)));
        }
        jdbc.update("INSERT INTO ledger_record_outbox (event_id, ledger_id, record_id, aggregate_version, payload) "
                        + "VALUES (?, ?, ?, ?, ?)",
                eventId, record.getLedgerId(), record.getId(), version, event.toString());
    }

    @AllArgsConstructor
    private static final class LedgerSettings {
        final String currency;
        final ZoneId timeZone;
    }
}
