ALTER TABLE ledger_record
    DROP CHECK chk_record_shape,
    ADD COLUMN original_record_id BIGINT NULL AFTER to_account_id,
    ADD CONSTRAINT fk_record_original FOREIGN KEY (original_record_id) REFERENCES ledger_record (id),
    ADD CONSTRAINT chk_record_shape CHECK (
        (CAST(type AS BINARY) IN ('INCOME', 'EXPENSE') AND category_id IS NOT NULL
            AND to_account_id IS NULL AND original_record_id IS NULL)
        OR (CAST(type AS BINARY) = 'TRANSFER' AND category_id IS NULL AND to_account_id IS NOT NULL
            AND account_id <> to_account_id AND original_record_id IS NULL)
        OR (CAST(type AS BINARY) = 'REFUND' AND category_id IS NOT NULL AND to_account_id IS NULL
            AND original_record_id IS NOT NULL)
    );
