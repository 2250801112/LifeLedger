ALTER TABLE ledger_import_task
    ADD COLUMN imported_count INT NOT NULL DEFAULT 0,
    ADD COLUMN skipped_count INT NOT NULL DEFAULT 0,
    ADD COLUMN failed_count INT NOT NULL DEFAULT 0,
    ADD KEY idx_import_task_status (status, id);

ALTER TABLE ledger_import_row
    ADD COLUMN record_id BIGINT,
    ADD KEY idx_import_row_status (task_id, status, line_number);
