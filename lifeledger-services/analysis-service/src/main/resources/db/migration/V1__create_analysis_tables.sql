CREATE TABLE analysis_ledger (
    ledger_id BIGINT NOT NULL PRIMARY KEY,
    source_order BIGINT NOT NULL DEFAULT 0,
    updated_at DATETIME(6)
) ENGINE = InnoDB;

CREATE TABLE analysis_projection (
    record_id BIGINT NOT NULL PRIMARY KEY,
    ledger_id BIGINT NOT NULL,
    aggregate_version BIGINT NOT NULL,
    stat_month VARCHAR(9) CHARACTER SET ascii,
    category_id BIGINT,
    income DECIMAL(38,2) NOT NULL,
    net_expense DECIMAL(38,2) NOT NULL,
    deleted BOOLEAN NOT NULL
) ENGINE = InnoDB;

CREATE TABLE analysis_processed_event (
    event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY
) ENGINE = InnoDB;

CREATE TABLE analysis_month (
    ledger_id BIGINT NOT NULL,
    stat_month VARCHAR(9) CHARACTER SET ascii NOT NULL,
    income DECIMAL(38,2) NOT NULL,
    net_expense DECIMAL(38,2) NOT NULL,
    PRIMARY KEY (ledger_id, stat_month)
) ENGINE = InnoDB;

CREATE TABLE analysis_category_month (
    ledger_id BIGINT NOT NULL,
    stat_month VARCHAR(9) CHARACTER SET ascii NOT NULL,
    category_id BIGINT NOT NULL,
    net_expense DECIMAL(38,2) NOT NULL,
    PRIMARY KEY (ledger_id, stat_month, category_id)
) ENGINE = InnoDB;

CREATE TABLE analysis_budget (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    ledger_id BIGINT NOT NULL,
    owner_id BIGINT NOT NULL,
    stat_month VARCHAR(9) CHARACTER SET ascii NOT NULL,
    scope_key BIGINT NOT NULL,
    amount_limit DECIMAL(18,2) NOT NULL,
    UNIQUE KEY uk_analysis_budget_scope (ledger_id, stat_month, scope_key),
    CONSTRAINT chk_analysis_budget_limit CHECK (amount_limit > 0),
    CONSTRAINT chk_analysis_budget_scope CHECK (scope_key >= 0)
) ENGINE = InnoDB;

CREATE TABLE analysis_budget_trigger (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    budget_id BIGINT NOT NULL,
    threshold_percent TINYINT UNSIGNED NOT NULL,
    UNIQUE KEY uk_analysis_budget_threshold (budget_id, threshold_percent),
    CONSTRAINT fk_analysis_trigger_budget FOREIGN KEY (budget_id) REFERENCES analysis_budget (id),
    CONSTRAINT chk_analysis_trigger_threshold CHECK (threshold_percent IN (80, 100))
) ENGINE = InnoDB;

CREATE TABLE analysis_alert_outbox (
    trigger_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    payload JSON NOT NULL,
    attempts BIGINT NOT NULL DEFAULT 0,
    available_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_analysis_alert_due (available_at, trigger_id),
    CONSTRAINT fk_analysis_outbox_trigger FOREIGN KEY (trigger_id) REFERENCES analysis_budget_trigger (id)
) ENGINE = InnoDB;
