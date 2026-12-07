ALTER TABLE ledger_record_outbox
    ADD COLUMN available_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    ADD COLUMN published_at TIMESTAMP(3) NULL,
    ADD COLUMN attempts BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN last_failure VARCHAR(64) CHARACTER SET ascii NULL,
    ADD KEY idx_record_outbox_pending (published_at, available_at, created_at, event_id);

CREATE TABLE ledger_record_backfill (
    id TINYINT NOT NULL,
    last_record_id BIGINT NOT NULL,
    through_record_id BIGINT NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;

INSERT INTO ledger_record_backfill (id, last_record_id, through_record_id)
SELECT 1, 0, COALESCE(MAX(id), 0)
FROM ledger_record;
