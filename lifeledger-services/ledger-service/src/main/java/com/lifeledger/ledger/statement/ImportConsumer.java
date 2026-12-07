package com.lifeledger.ledger.statement;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Types;
import java.util.List;

@Component
@Profile("imports")
@RequiredArgsConstructor
class ImportConsumer {

    private final ImportTaskMapper tasks;
    private final JdbcTemplate jdbc;
    private final ImportObjects objects;
    private final ImportParser parser;
    private final TransactionTemplate transactions;

    @RabbitListener(queues = ImportConfiguration.PARSE_QUEUE)
    public void parse(String taskId) {
        long id = Long.parseLong(taskId);
        jdbc.update("UPDATE ledger_import_task SET status = 'PARSING' WHERE id = ? AND status = 'CREATED'", id);
        transactions.executeWithoutResult(status -> {
            ImportTask task = tasks.selectOne(Wrappers.<ImportTask>lambdaQuery()
                    .eq(ImportTask::getId, id).last("FOR UPDATE"));
            if (task.getStatus() != ImportTask.Status.PARSING) {
                return;
            }
            try {
                List<ImportParser.Row> rows = parser.parse(task.getLedgerId(), objects.read(task.getObjectKey()));
                jdbc.batchUpdate("INSERT INTO ledger_import_row "
                                + "(task_id, line_number, status, fields_json, error_code) VALUES (?, ?, ?, ?, ?)",
                        rows, 200, (statement, row) -> {
                            statement.setLong(1, id);
                            statement.setInt(2, row.line);
                            statement.setString(3, row.status);
                            statement.setString(4, row.fields);
                            statement.setObject(5, row.errorCode, Types.VARCHAR);
                        });
                jdbc.update("UPDATE ledger_import_task SET status = 'PREVIEW_READY', row_count = ? WHERE id = ?",
                        rows.size(), id);
            } catch (ImportParser.InvalidFile error) {
                jdbc.update("UPDATE ledger_import_task SET status = 'FAILED', error_code = ? WHERE id = ?",
                        error.getMessage(), id);
            }
        });
    }

    @RabbitListener(queues = ImportConfiguration.DEAD_QUEUE, containerFactory = "importFailureListener")
    public void markFailed(String taskId) {
        jdbc.update("UPDATE ledger_import_task SET status = 'FAILED', error_code = 'PARSE_DEPENDENCY_UNAVAILABLE' "
                + "WHERE id = ? AND status IN ('CREATED', 'PARSING')", Long.parseLong(taskId));
    }
}
