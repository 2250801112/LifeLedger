CREATE TABLE ledger_record (
    id BIGINT NOT NULL AUTO_INCREMENT,
    ledger_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    category_id BIGINT NOT NULL,
    type VARCHAR(7) CHARACTER SET ascii NOT NULL,
    amount DECIMAL(18,2) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    note VARCHAR(200) NOT NULL,
    version INT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_record_ledger_time (ledger_id, occurred_at DESC, id DESC),
    CONSTRAINT fk_record_ledger FOREIGN KEY (ledger_id) REFERENCES ledger_book (id),
    CONSTRAINT fk_record_account FOREIGN KEY (account_id) REFERENCES ledger_account (id),
    CONSTRAINT fk_record_category FOREIGN KEY (category_id) REFERENCES ledger_category (id),
    CONSTRAINT chk_record_amount CHECK (amount > 0),
    CONSTRAINT chk_record_type CHECK (CAST(type AS BINARY) IN ('INCOME', 'EXPENSE'))
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;

CREATE TABLE ledger_record_creation (
    owner_id BIGINT NOT NULL,
    ledger_id BIGINT NOT NULL,
    request_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_hash CHAR(64) CHARACTER SET ascii NOT NULL,
    response_json JSON,
    PRIMARY KEY (owner_id, ledger_id, request_key),
    CONSTRAINT fk_record_creation_ledger FOREIGN KEY (ledger_id) REFERENCES ledger_book (id)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;
