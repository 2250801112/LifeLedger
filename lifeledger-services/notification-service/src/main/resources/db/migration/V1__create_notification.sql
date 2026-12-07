CREATE TABLE notification (
    id BIGINT NOT NULL AUTO_INCREMENT,
    trigger_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    owner_id BIGINT NOT NULL,
    ledger_id BIGINT NOT NULL,
    budget_id BIGINT NOT NULL,
    month_key VARCHAR(13) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    category_id BIGINT,
    threshold TINYINT NOT NULL,
    spent DECIMAL(38,2) NOT NULL,
    limit_amount DECIMAL(18,2) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    read_at DATETIME(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_notification_trigger (trigger_id),
    KEY idx_notification_owner_id (owner_id, id DESC)
) ENGINE = InnoDB DEFAULT CHARACTER SET = utf8mb4;
