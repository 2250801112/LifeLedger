package com.lifeledger.ledger.record;

import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("statistics")
@RequiredArgsConstructor
class RecordBackfill {

    private static final int BATCH_SIZE = 100;

    private final JdbcTemplate jdbc;
    private final LedgerRecordMapper records;
    private final RecordChangeOutbox outbox;

    @Scheduled(fixedDelay = 1000)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void enqueue() {
        var cursors = jdbc.query("SELECT last_record_id, through_record_id FROM ledger_record_backfill "
                        + "WHERE id = 1 AND last_record_id < through_record_id FOR UPDATE",
                (row, index) -> new Cursor(row.getLong(1), row.getLong(2)));
        if (cursors.isEmpty()) {
            return;
        }
        Cursor cursor = cursors.get(0);
        var candidates = records.withoutOutbox(cursor.after, cursor.through, BATCH_SIZE);
        long last = candidates.size() == BATCH_SIZE ? candidates.get(BATCH_SIZE - 1).getId() : cursor.through;
        // Live writes may have replaced candidates while this batch waited for their ledger locks.
        candidates.stream().map(LedgerRecord::getLedgerId).distinct().sorted().forEach(outbox::lockLedger);
        for (LedgerRecord record : records.withoutOutbox(cursor.after, last, BATCH_SIZE)) {
            LedgerRecord original = record.getType() == LedgerRecordType.REFUND
                    ? records.selectById(record.getOriginalRecordId()) : null;
            outbox.append(record, original, false);
        }
        jdbc.update("UPDATE ledger_record_backfill SET last_record_id = ? WHERE id = 1", last);
    }

    @AllArgsConstructor
    private static final class Cursor {
        final long after;
        final long through;
    }
}
