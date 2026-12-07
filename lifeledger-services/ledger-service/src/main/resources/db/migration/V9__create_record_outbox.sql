CREATE TABLE ledger_record_outbox (
    event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    record_id BIGINT NOT NULL,
    aggregate_version BIGINT NOT NULL,
    payload JSON NOT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (event_id),
    UNIQUE KEY uk_record_outbox_version (record_id, aggregate_version)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;
