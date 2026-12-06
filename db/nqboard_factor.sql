-- 初始化与已有环境增量执行共用。快照清单引用不可变的采集分片 ID。
USE `nqboard`;

CREATE TABLE IF NOT EXISTS factor_ingest_batch (
    id BIGINT NOT NULL AUTO_INCREMENT,
    request_key CHAR(64) NOT NULL,
    caller VARCHAR(96) NOT NULL,
    dataset VARCHAR(32) NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    reason VARCHAR(200) NOT NULL,
    status VARCHAR(24) NOT NULL,
    attempt INT NOT NULL DEFAULT 0,
    lease_until DATETIME(3),
    retry_at DATETIME(3),
    snapshot_id BIGINT,
    expected_count INT NOT NULL DEFAULT 0,
    received_count INT NOT NULL DEFAULT 0,
    suspended_count INT NOT NULL DEFAULT 0,
    gap_count INT NOT NULL DEFAULT 0,
    error VARCHAR(255),
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_batch_request (request_key),
    KEY idx_factor_batch_work (status, retry_at, lease_until),
    KEY idx_factor_batch_date (start_date, end_date, id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_ingest_slice (
    id BIGINT NOT NULL AUTO_INCREMENT,
    batch_id BIGINT NOT NULL,
    record_slice_id BIGINT,
    attempt INT NOT NULL,
    trade_date DATE NOT NULL,
    dataset VARCHAR(32) NOT NULL,
    source VARCHAR(32) NOT NULL,
    coverage VARCHAR(24) NOT NULL,
    expected_count INT NOT NULL,
    received_count INT NOT NULL,
    suspended_count INT NOT NULL,
    gap_count INT NOT NULL,
    available_at DATETIME(3) NOT NULL,
    error VARCHAR(255),
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_slice_attempt (batch_id, attempt, trade_date, dataset),
    KEY idx_factor_slice_date (trade_date, dataset, coverage, id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_ingest_gap (
    id BIGINT NOT NULL AUTO_INCREMENT,
    batch_id BIGINT NOT NULL,
    slice_id BIGINT NOT NULL,
    trade_date DATE NOT NULL,
    dataset VARCHAR(32) NOT NULL,
    business_key VARCHAR(150) NOT NULL,
    reason VARCHAR(56) NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_gap_key (slice_id, business_key, reason),
    KEY idx_factor_gap_batch (batch_id, id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_source_record (
    id BIGINT NOT NULL AUTO_INCREMENT,
    slice_id BIGINT NOT NULL,
    business_key VARCHAR(150) NOT NULL,
    content_hash CHAR(64) NOT NULL,
    raw_payload JSON NOT NULL,
    payload JSON NOT NULL,
    event_at DATETIME(3),
    first_seen_at DATETIME(3) NOT NULL,
    available_at DATETIME(3) NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_record_key (slice_id, business_key),
    KEY idx_factor_record_version (business_key, content_hash, available_at)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_snapshot (
    id BIGINT NOT NULL AUTO_INCREMENT,
    batch_id BIGINT NOT NULL,
    trade_date DATE NOT NULL,
    target_date DATE NOT NULL,
    available_at DATETIME(3) NOT NULL,
    manifest JSON NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_snapshot_date (trade_date),
    KEY idx_factor_snapshot_batch (batch_id, id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_snapshot_item (
    id BIGINT NOT NULL AUTO_INCREMENT,
    snapshot_id BIGINT NOT NULL,
    dataset VARCHAR(32) NOT NULL,
    slice_id BIGINT NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_snapshot_item (snapshot_id, dataset),
    KEY idx_factor_snapshot_item_slice (slice_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_selection_task (
    id BIGINT NOT NULL AUTO_INCREMENT,
    snapshot_id BIGINT NOT NULL,
    target_date DATE NOT NULL,
    status VARCHAR(24) NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_task_snapshot (snapshot_id),
    KEY idx_factor_task_pending (status, id)
) ENGINE=InnoDB;

-- 数据集使用相同的不可变记录与时间语义；按分片定位版本，按类型读取标准字段。
CREATE OR REPLACE VIEW factor_versioned_record AS
SELECT s.id AS slice_id, s.trade_date, s.dataset, s.source, s.coverage, r.business_key, r.content_hash,
       r.payload, r.event_at, r.first_seen_at, r.available_at
FROM factor_ingest_slice s
JOIN factor_source_record r ON r.slice_id = COALESCE(s.record_slice_id, s.id);

CREATE OR REPLACE VIEW factor_daily_bar AS
SELECT v.slice_id, v.trade_date, v.source, v.business_key AS security_code,
       JSON_VALUE(v.payload, '$.asset_type' RETURNING CHAR(12)) AS asset_type,
       JSON_VALUE(v.payload, '$.open' RETURNING DECIMAL(20,8)) AS open_price,
       JSON_VALUE(v.payload, '$.high' RETURNING DECIMAL(20,8)) AS high_price,
       JSON_VALUE(v.payload, '$.low' RETURNING DECIMAL(20,8)) AS low_price,
       JSON_VALUE(v.payload, '$.close' RETURNING DECIMAL(20,8)) AS close_price,
       JSON_VALUE(v.payload, '$.pre_close' RETURNING DECIMAL(20,8)) AS previous_close,
       JSON_VALUE(v.payload, '$.volume_shares' RETURNING DECIMAL(25,4)) AS volume_shares,
       JSON_VALUE(v.payload, '$.amount_yuan' RETURNING DECIMAL(25,4)) AS amount_yuan,
       v.content_hash, v.event_at, v.first_seen_at, v.available_at
FROM factor_versioned_record v
WHERE v.dataset IN ('DAILY', 'INDEX_DAILY');

CREATE OR REPLACE VIEW factor_daily_metric AS
SELECT v.slice_id, v.trade_date, v.source, v.dataset, v.business_key AS security_code,
       JSON_VALUE(v.payload, '$.turnover_ratio' RETURNING DECIMAL(18,10)) AS turnover_ratio,
       JSON_VALUE(v.payload, '$.float_market_cap_yuan' RETURNING DECIMAL(25,4)) AS float_market_cap_yuan,
       JSON_VALUE(v.payload, '$.adj_factor' RETURNING DECIMAL(20,8)) AS adjustment_factor,
       JSON_VALUE(v.payload, '$.up_limit' RETURNING DECIMAL(20,8)) AS upper_limit,
       JSON_VALUE(v.payload, '$.down_limit' RETURNING DECIMAL(20,8)) AS lower_limit,
       v.content_hash, v.event_at, v.first_seen_at, v.available_at
FROM factor_versioned_record v
WHERE v.dataset IN ('DAILY_BASIC', 'ADJ_FACTOR', 'STK_LIMIT');

CREATE TABLE IF NOT EXISTS factor_selection_run (
    id BIGINT NOT NULL AUTO_INCREMENT,
    snapshot_id BIGINT NOT NULL,
    strategy_version VARCHAR(48) NOT NULL,
    trade_date DATE NOT NULL,
    target_date DATE NOT NULL,
    status VARCHAR(24) NOT NULL,
    gate_status VARCHAR(24) NOT NULL,
    selected_count INT NOT NULL,
    detail JSON NOT NULL,
    reason VARCHAR(80),
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_selection (snapshot_id,strategy_version),
    KEY idx_factor_selection_target (target_date,id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_rank_item (
    id BIGINT NOT NULL AUTO_INCREMENT,
    run_id BIGINT NOT NULL,
    kind VARCHAR(16) NOT NULL,
    object_code VARCHAR(32) NOT NULL,
    sector_code VARCHAR(32),
    selection_status VARCHAR(24) NOT NULL,
    rank_no INT NOT NULL,
    score DECIMAL(22,12),
    detail JSON NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_rank_object (run_id,kind,object_code),
    KEY idx_factor_rank_list (run_id,kind,rank_no,id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_backtest_run (
    id BIGINT NOT NULL AUTO_INCREMENT,
    request_key CHAR(64) NOT NULL,
    strategy_version VARCHAR(48) NOT NULL,
    cost_model VARCHAR(48) NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    initial_cash DECIMAL(20,2) NOT NULL,
    experiment_groups JSON NOT NULL,
    status VARCHAR(24) NOT NULL,
    attempt INT NOT NULL DEFAULT 0,
    progress INT NOT NULL DEFAULT 0,
    lease_until DATETIME(3),
    cutoff_at DATETIME(3) NOT NULL,
    report JSON,
    error VARCHAR(96),
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_backtest_request (request_key),
    KEY idx_factor_backtest_work (status,lease_until,id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_backtest_fill (
    id BIGINT NOT NULL AUTO_INCREMENT,
    run_id BIGINT NOT NULL,
    attempt INT NOT NULL,
    run_group VARCHAR(24) NOT NULL,
    stock_code VARCHAR(16) NOT NULL,
    signal_date DATE NOT NULL,
    trade_date DATE NOT NULL,
    side VARCHAR(8) NOT NULL,
    reason VARCHAR(48),
    quantity BIGINT NOT NULL,
    price DECIMAL(20,8),
    fee DECIMAL(20,2),
    adjustment DECIMAL(20,2),
    snapshot_id BIGINT NOT NULL,
    bar_record_id BIGINT,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    KEY idx_factor_fill_page (run_id,attempt,run_group,id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_scenario_card (
    id BIGINT NOT NULL AUTO_INCREMENT,
    selection_run_id BIGINT NOT NULL,
    snapshot_id BIGINT NOT NULL,
    selection_date DATE NOT NULL,
    target_date DATE NOT NULL,
    stock_code VARCHAR(24) NOT NULL,
    stock_name VARCHAR(128),
    sector_code VARCHAR(24),
    status VARCHAR(36) NOT NULL,
    active_version INT NOT NULL,
    plan JSON NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_card_selection (selection_run_id,stock_code),
    KEY idx_factor_card_target (target_date,id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_scenario_version (
    id BIGINT NOT NULL AUTO_INCREMENT,
    card_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    stage VARCHAR(32) NOT NULL,
    status VARCHAR(36) NOT NULL,
    cutoff DATETIME(3) NOT NULL,
    detail JSON NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_card_version (card_id,version_no)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_intraday_minute (
    id BIGINT NOT NULL AUTO_INCREMENT,
    stock_code VARCHAR(24) NOT NULL,
    minute_end DATETIME(3) NOT NULL,
    available_at DATETIME(3) NOT NULL,
    source VARCHAR(24) NOT NULL,
    content_hash CHAR(64) NOT NULL,
    open_price DECIMAL(24,8) NOT NULL,
    high_price DECIMAL(24,8) NOT NULL,
    low_price DECIMAL(24,8) NOT NULL,
    close_price DECIMAL(24,8) NOT NULL,
    volume DECIMAL(24,8) NOT NULL,
    amount DECIMAL(24,8) NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_minute_version (stock_code,minute_end,content_hash),
    KEY idx_factor_minute_time (minute_end,stock_code,available_at,id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_intraday_notice (
    id BIGINT NOT NULL AUTO_INCREMENT,
    notice_key CHAR(64) NOT NULL,
    stock_code VARCHAR(24) NOT NULL,
    ann_date DATE NOT NULL,
    event_at DATETIME(3),
    available_at DATETIME(3) NOT NULL,
    title VARCHAR(400) NOT NULL,
    url VARCHAR(1000),
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_notice (notice_key),
    KEY idx_factor_notice_date (stock_code,ann_date,available_at,id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_rule_signal (
    id BIGINT NOT NULL AUTO_INCREMENT,
    card_id BIGINT NOT NULL,
    card_version INT NOT NULL,
    selection_date DATE NOT NULL,
    target_date DATE NOT NULL,
    stock_code VARCHAR(24) NOT NULL,
    pattern VARCHAR(40) NOT NULL,
    status VARCHAR(36) NOT NULL,
    trigger_minute DATETIME(3) NOT NULL,
    received_at DATETIME(3) NOT NULL,
    reference_price DECIMAL(24,8) NOT NULL,
    detail JSON NOT NULL,
    invalidation JSON,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_card_signal (card_id,pattern),
    KEY idx_factor_signal_target (target_date,id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_signal_change (
    id BIGINT NOT NULL AUTO_INCREMENT,
    signal_id BIGINT NOT NULL,
    changed_at DATETIME(3) NOT NULL,
    change_type VARCHAR(32) NOT NULL,
    status VARCHAR(36) NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    KEY idx_factor_signal_changes (signal_id,id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_intraday_day (
    id BIGINT NOT NULL AUTO_INCREMENT,
    target_date DATE NOT NULL,
    status VARCHAR(36) NOT NULL,
    lease_token VARCHAR(40),
    lease_until DATETIME(3),
    updated_at DATETIME(3) NOT NULL,
    detail JSON NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_intraday_target (target_date)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_agent_job (
    id BIGINT NOT NULL AUTO_INCREMENT,
    target_id BIGINT NOT NULL,
    task VARCHAR(24) NOT NULL,
    card_version INT NOT NULL,
    target_date DATE NOT NULL,
    status VARCHAR(32) NOT NULL,
    request JSON NOT NULL,
    deployment JSON NOT NULL,
    deadline DATETIME(3) NOT NULL,
    available_at DATETIME(3) NOT NULL,
    lease_until DATETIME(3),
    lease_token VARCHAR(40),
    attempt_count INT NOT NULL,
    result JSON,
    error_code VARCHAR(48),
    returned_at DATETIME(3),
    finished_at DATETIME(3),
    workflow_run_id VARCHAR(100),
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_agent_target (task,target_id,card_version),
    KEY idx_factor_agent_poll (task,status,available_at,id),
    KEY idx_factor_agent_lease (task,status,lease_until,id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_agent_attempt (
    id BIGINT NOT NULL AUTO_INCREMENT,
    job_id BIGINT NOT NULL,
    attempt_no INT NOT NULL,
    status VARCHAR(32) NOT NULL,
    started_at DATETIME(3) NOT NULL,
    finished_at DATETIME(3),
    duration_millis BIGINT,
    workflow_run_id VARCHAR(100),
    response JSON,
    error_code VARCHAR(48),
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_agent_attempt (job_id,attempt_no)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_signal_stream (
    id BIGINT NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id)
) ENGINE=InnoDB;

INSERT IGNORE INTO factor_signal_stream (id) VALUES (1);

CREATE TABLE IF NOT EXISTS factor_backtest_policy (
    id BIGINT NOT NULL AUTO_INCREMENT,
    run_id BIGINT NOT NULL,
    detail JSON NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_backtest_policy (run_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS factor_backtest_fill_trace (
    id BIGINT NOT NULL AUTO_INCREMENT,
    fill_id BIGINT NOT NULL,
    detail JSON NOT NULL,
    create_by VARCHAR(64),
    create_time DATETIME(3),
    update_by VARCHAR(64),
    update_time DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_factor_backtest_fill_trace (fill_id)
) ENGINE=InnoDB;
