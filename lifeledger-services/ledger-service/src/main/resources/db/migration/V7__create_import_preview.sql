CREATE TABLE ledger_import_task (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    ledger_id BIGINT NOT NULL,
    object_key CHAR(40) CHARACTER SET ascii NOT NULL UNIQUE,
    status VARCHAR(16) CHARACTER SET ascii NOT NULL,
    row_count INT NOT NULL DEFAULT 0,
    error_code VARCHAR(32) CHARACTER SET ascii,
    CONSTRAINT fk_import_ledger FOREIGN KEY (ledger_id) REFERENCES ledger_book (id)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;

CREATE TABLE ledger_import_row (
    task_id BIGINT NOT NULL,
    line_number INT NOT NULL,
    status VARCHAR(20) CHARACTER SET ascii NOT NULL,
    fields_json JSON NOT NULL,
    error_code VARCHAR(32) CHARACTER SET ascii,
    PRIMARY KEY (task_id, line_number),
    CONSTRAINT fk_import_row_task FOREIGN KEY (task_id) REFERENCES ledger_import_task (id)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;

CREATE TABLE ledger_import_outbox (
    task_id BIGINT NOT NULL PRIMARY KEY,
    available_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    attempts INT NOT NULL DEFAULT 0,
    KEY idx_import_outbox_available (available_at, task_id),
    CONSTRAINT fk_import_outbox_task FOREIGN KEY (task_id) REFERENCES ledger_import_task (id)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;
