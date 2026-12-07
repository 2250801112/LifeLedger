CREATE TABLE ledger_account (
    id BIGINT NOT NULL AUTO_INCREMENT,
    ledger_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_ledger_account_ledger_id (ledger_id, id),
    CONSTRAINT fk_ledger_account_book FOREIGN KEY (ledger_id) REFERENCES ledger_book (id)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;
