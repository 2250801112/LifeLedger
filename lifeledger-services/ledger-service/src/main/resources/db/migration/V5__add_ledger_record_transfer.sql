ALTER TABLE ledger_record
    DROP CHECK chk_record_type,
    MODIFY COLUMN type VARCHAR(8) CHARACTER SET ascii NOT NULL,
    MODIFY COLUMN category_id BIGINT NULL,
    ADD COLUMN to_account_id BIGINT NULL AFTER account_id,
    ADD CONSTRAINT fk_record_to_account FOREIGN KEY (to_account_id) REFERENCES ledger_account (id),
    ADD CONSTRAINT chk_record_shape CHECK (
        (CAST(type AS BINARY) IN ('INCOME', 'EXPENSE') AND category_id IS NOT NULL AND to_account_id IS NULL)
        OR (CAST(type AS BINARY) = 'TRANSFER' AND category_id IS NULL AND to_account_id IS NOT NULL
            AND account_id <> to_account_id)
    );
