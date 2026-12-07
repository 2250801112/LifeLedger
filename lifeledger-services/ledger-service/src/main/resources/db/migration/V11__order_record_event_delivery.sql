ALTER TABLE ledger_record_outbox
    ADD COLUMN ledger_id BIGINT,
    ADD COLUMN dispatch_order BIGINT;

UPDATE ledger_record_outbox o
JOIN (
    SELECT event_id,
           CAST(JSON_UNQUOTE(JSON_EXTRACT(payload, '$.snapshot.ledgerId')) AS SIGNED) AS ledger_id,
           ROW_NUMBER() OVER (ORDER BY created_at, event_id) AS dispatch_order
    FROM ledger_record_outbox
) legacy ON legacy.event_id = o.event_id
SET o.ledger_id = legacy.ledger_id,
    o.dispatch_order = legacy.dispatch_order,
    o.published_at = NULL;

ALTER TABLE ledger_record_outbox
    MODIFY COLUMN ledger_id BIGINT NOT NULL,
    MODIFY COLUMN dispatch_order BIGINT NOT NULL AUTO_INCREMENT,
    ADD UNIQUE KEY uk_record_outbox_dispatch_order (dispatch_order),
    ADD KEY idx_record_outbox_ledger_pending (ledger_id, published_at, dispatch_order),
    ADD KEY idx_record_outbox_ledger_watermark (ledger_id, dispatch_order);
