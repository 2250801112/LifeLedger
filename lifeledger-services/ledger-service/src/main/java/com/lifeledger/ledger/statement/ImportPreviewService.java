package com.lifeledger.ledger.statement;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lifeledger.ledger.book.LedgerBookService;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@Profile("imports")
@RequiredArgsConstructor
class ImportPreviewService {

    private static final Logger LOG = LoggerFactory.getLogger(ImportPreviewService.class);

    private final LedgerBookService books;
    private final ImportObjects objects;
    private final ImportTaskMapper tasks;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    @Transactional
    public ImportTask.Response upload(long owner, long ledger, MultipartFile file) {
        books.requireOwnedLedger(owner, ledger);
        String filename = file.getOriginalFilename();
        if (file.isEmpty() || filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "INVALID_CSV");
        }
        String key = UUID.randomUUID() + ".csv";
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        objects.delete(key);
                    } catch (ImportObjects.StorageFailure error) {
                        LOG.error("Failed to clean up rolled-back import object key={}", key, error);
                    }
                }
            }
        });
        try {
            objects.put(key, file);
        } catch (ImportObjects.StorageFailure error) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE", error);
        }
        ImportTask task = new ImportTask(ledger, key);
        tasks.insert(task);
        jdbc.update("INSERT INTO ledger_import_outbox (task_id) VALUES (?)", task.getId());
        return new ImportTask.Response(task);
    }

    ImportTask.Response status(long owner, long id) {
        return new ImportTask.Response(ownedTask(owner, id));
    }

    List<PreviewRow> preview(long owner, long id) {
        ImportTask task = ownedTask(owner, id);
        if (task.getRowCount() == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "PREVIEW_NOT_READY");
        }
        return jdbc.query("SELECT line_number, status, fields_json, error_code, record_id FROM ledger_import_row "
                        + "WHERE task_id = ? ORDER BY line_number",
                (rs, index) -> new PreviewRow(rs.getInt(1), rs.getString(2), parseFields(rs.getString(3)),
                        rs.getString(4), rs.getString(5)),
                id);
    }

    ImportTask lockOwnedTask(long owner, long id) {
        ImportTask task = tasks.selectOwnedForUpdate(owner, id);
        if (task == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NOT_FOUND");
        }
        return task;
    }

    private ImportTask ownedTask(long owner, long id) {
        ImportTask task = tasks.selectById(id);
        if (task == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "NOT_FOUND");
        }
        books.requireOwnedLedger(owner, task.getLedgerId());
        return task;
    }

    private JsonNode parseFields(String fields) {
        try {
            return json.readTree(fields);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    @Getter
    @AllArgsConstructor
    static final class PreviewRow {
        private final int lineNumber;
        private final String status;
        private final JsonNode fields;
        private final String errorCode;
        private final String recordId;
    }
}
