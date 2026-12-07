CREATE TABLE ledger_category (
    id BIGINT NOT NULL AUTO_INCREMENT,
    ledger_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    type VARCHAR(7) CHARACTER SET ascii NOT NULL,
    created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_ledger_category_ledger_id (ledger_id, id),
    CONSTRAINT fk_ledger_category_book FOREIGN KEY (ledger_id) REFERENCES ledger_book (id),
    CONSTRAINT chk_ledger_category_type CHECK (CAST(type AS BINARY) IN ('INCOME', 'EXPENSE'))
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;
