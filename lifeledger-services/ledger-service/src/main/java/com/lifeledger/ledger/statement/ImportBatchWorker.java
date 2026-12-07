package com.lifeledger.ledger.statement;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifeledger.ledger.record.LedgerRecordService;
import com.lifeledger.ledger.record.RecordRequest;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@Component
@Profile("imports")
@RequiredArgsConstructor
class ImportBatchWorker {

    private static final int BATCH_SIZE = 50;

    private final PlatformTransactionManager transactionManager;
    private final ImportTaskMapper tasks;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final LedgerRecordService records;

    @Scheduled(fixedDelayString = "${lifeledger.imports.batch-delay-ms:500}")
    public void process() {
        TransactionTemplate batch = new TransactionTemplate(transactionManager);
        // Later refunds must see earlier batches and manual refunds committed before the original row lock.
        batch.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        batch.executeWithoutResult(status -> processBatch());
    }

    private void processBatch() {
        // The task is the durable work queue. A process exit rolls back only the active batch.
        ImportTask task = tasks.selectOne(Wrappers.<ImportTask>lambdaQuery()
                .eq(ImportTask::getStatus, ImportTask.Status.IMPORTING)
                .orderByAsc(ImportTask::getId).last("LIMIT 1 FOR UPDATE SKIP LOCKED"));
        if (task == null) {
            return;
        }
        long id = task.getId();
        var rows = jdbc.query("SELECT line_number, fields_json FROM ledger_import_row "
                        + "WHERE task_id = ? AND status = 'PENDING' ORDER BY line_number LIMIT ?",
                (rs, index) -> new Row(rs.getInt(1), rs.getString(2)), id, BATCH_SIZE);
        var changes = new ArrayList<LedgerRecordService.NewRecord>();
        for (Row row : rows) {
            writeRow(task, row, changes);
        }
        records.appendImportedChanges(changes);
        int imported = changes.size();
        int totalImported = task.getImportedCount() + imported;
        int totalFailed = task.getFailedCount() + rows.size() - imported;
        String status = finishStatus(task, totalImported, totalFailed);
        jdbc.update("UPDATE ledger_import_task SET status = ?, imported_count = ?, failed_count = ? WHERE id = ?",
                status, totalImported, totalFailed, id);
    }

    private void writeRow(ImportTask task, Row row, List<LedgerRecordService.NewRecord> changes) {
        LedgerRecordService.NewRecord record;
        try {
            RecordRequest request = json.readValue(row.fields, RecordRequest.class);
            record = records.importRecord(task.getLedgerId(), request);
        } catch (JsonProcessingException invalid) {
            failRow(task.getId(), row.line, "INVALID_RECORD");
            return;
        } catch (ResponseStatusException invalid) {
            failRow(task.getId(), row.line, invalid.getReason());
            return;
        }
        jdbc.update("UPDATE ledger_import_row SET status = 'IMPORTED', record_id = ? "
                + "WHERE task_id = ? AND line_number = ?", record.getId(), task.getId(), row.line);
        changes.add(record);
    }

    private void failRow(long id, int line, String reason) {
        jdbc.update("UPDATE ledger_import_row SET status = 'FAILED', error_code = ? "
                + "WHERE task_id = ? AND line_number = ?", reason, id, line);
    }

    private static String finishStatus(ImportTask task, int imported, int failed) {
        if (imported + failed + task.getSkippedCount() < task.getRowCount()) {
            return "IMPORTING";
        }
        if (failed == 0) {
            return "SUCCEEDED";
        }
        return imported == 0 ? "FAILED" : "PARTIAL_FAILED";
    }

    @AllArgsConstructor
    private static final class Row {
        final int line;
        final String fields;
    }
}
