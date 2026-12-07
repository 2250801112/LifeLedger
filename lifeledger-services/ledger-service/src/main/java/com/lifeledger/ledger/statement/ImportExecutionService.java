package com.lifeledger.ledger.statement;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Profile("imports")
@RequiredArgsConstructor
class ImportExecutionService {

    private final ImportPreviewService previews;
    private final ImportTaskMapper tasks;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    @Transactional
    public ImportTask.Response confirm(long owner, long id, ImportSelection selection) {
        ImportTask task = previews.lockOwnedTask(owner, id);
        if (task.getRowCount() == 0) {
            throw conflict("PREVIEW_NOT_READY");
        }
        Map<Integer, StagedRow> staged = selectedRows(id, selection);
        if (task.getStatus() != ImportTask.Status.PREVIEW_READY) {
            if (staged.values().stream().anyMatch(row -> row.status.equals("SKIPPED"))
                    || task.getRowCount() - task.getSkippedCount() != staged.size()) {
                throw conflict("IMPORT_ALREADY_CONFIRMED");
            }
            return new ImportTask.Response(task);
        }
        // Preserve the preview payload unless the user supplies corrected fields for this row.
        queueRows(id, selection, staged);
        int skipped = jdbc.update("UPDATE ledger_import_row SET status = 'SKIPPED' "
                + "WHERE task_id = ? AND status <> 'PENDING'", id);
        jdbc.update("UPDATE ledger_import_task SET status = 'IMPORTING', skipped_count = ? WHERE id = ?", skipped, id);
        return new ImportTask.Response(tasks.selectById(id));
    }

    @Transactional
    public ImportTask.Response retry(long owner, long id, ImportSelection selection) {
        ImportTask task = previews.lockOwnedTask(owner, id);
        if (task.getStatus() == ImportTask.Status.IMPORTING) {
            throw conflict("IMPORT_IN_PROGRESS");
        }
        if (task.getRowCount() == 0 || task.getStatus() == ImportTask.Status.PREVIEW_READY) {
            throw conflict("IMPORT_NOT_RETRYABLE");
        }
        Map<Integer, StagedRow> staged = selectedRows(id, selection);
        if (staged.values().stream().anyMatch(row -> !row.status.equals("FAILED") && !row.status.equals("IMPORTED"))) {
            throw ImportSelection.invalid();
        }
        int pending = queueRows(id, selection, staged);
        if (pending > 0) {
            jdbc.update("UPDATE ledger_import_task SET status = 'IMPORTING', failed_count = failed_count - ? WHERE id = ?",
                    pending, id);
        }
        return new ImportTask.Response(tasks.selectById(id));
    }

    private Map<Integer, StagedRow> selectedRows(long id, ImportSelection selection) {
        var numbers = selection.getRows().stream().map(ImportSelection.Row::getLineNumber).collect(Collectors.toList());
        var staged = namedJdbc.query("SELECT line_number, status, fields_json FROM ledger_import_row "
                        + "WHERE task_id = :id AND line_number IN (:numbers)", Map.of("id", id, "numbers", numbers),
                (rs, index) -> new StagedRow(rs.getInt(1), rs.getString(2), rs.getString(3)));
        if (staged.size() != numbers.size()) {
            throw ImportSelection.invalid();
        }
        return staged.stream().collect(Collectors.toMap(row -> row.line, Function.identity()));
    }

    private int queueRows(long id, ImportSelection selection, Map<Integer, StagedRow> staged) {
        var updates = selection.getRows().stream()
                .filter(row -> !staged.get(row.getLineNumber()).status.equals("IMPORTED"))
                .collect(Collectors.toList());
        jdbc.batchUpdate("UPDATE ledger_import_row SET status = 'PENDING', fields_json = ?, error_code = NULL "
                        + "WHERE task_id = ? AND line_number = ?", updates, 200, (statement, row) -> {
                    JsonNode fields = row.getFields();
                    statement.setString(1, fields == null ? staged.get(row.getLineNumber()).fields : fields.toString());
                    statement.setLong(2, id);
                    statement.setInt(3, row.getLineNumber());
                });
        return updates.size();
    }

    private static ResponseStatusException conflict(String code) {
        return new ResponseStatusException(HttpStatus.CONFLICT, code);
    }

    @AllArgsConstructor
    private static final class StagedRow {
        final int line;
        final String status;
        final String fields;
    }
}
