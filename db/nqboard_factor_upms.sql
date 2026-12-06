-- 新部署和已有库共用。非管理员角色按需分配菜单与补采权限。
USE nqboard;

INSERT IGNORE INTO sys_menu
    (menu_id, name, en_name, permission, path, parent_id, icon, visible, sort_order, keep_alive, embedded, menu_type, create_by)
VALUES
    (3300, '短线选股', 'Stock research', NULL, '/factor', -1, 'ele-TrendCharts', '1', 101, '0', '0', '0', 'admin'),
    (3301, '数据入库', 'Data ingestion', NULL, '/factor/ingest/index', 3300, 'ele-DataAnalysis', '1', 1, '0', '0', '0', 'admin'),
    (3302, '查看采集批次', 'View ingestion batches', 'factor_ingest_view', NULL, 3301, NULL, '1', 1, '0', NULL, '1', 'admin'),
    (3303, '提交数据补采', 'Backfill data', 'factor_ingest_backfill', NULL, 3301, NULL, '1', 2, '0', NULL, '1', 'admin');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id) VALUES (1, 3300), (1, 3301), (1, 3302), (1, 3303);

INSERT IGNORE INTO sys_menu
    (menu_id, name, en_name, permission, path, parent_id, icon, visible, sort_order, keep_alive, embedded, menu_type, create_by)
VALUES
    (3310, '候选池', 'Selection', NULL, '/factor/selection/index', 3300, 'ele-List', '1', 2, '0', '0', '0', 'admin'),
    (3311, '查看候选池', 'View selection', 'factor_selection_view', NULL, 3310, NULL, '1', 1, '0', NULL, '1', 'admin'),
    (3320, '历史回测', 'Backtests', NULL, '/factor/backtest/index', 3300, 'ele-TrendCharts', '1', 5, '0', '0', '0', 'admin'),
    (3321, '查看历史回测', 'View backtests', 'factor_backtest_view', NULL, 3320, NULL, '1', 1, '0', NULL, '1', 'admin'),
    (3322, '提交历史回测', 'Run backtests', 'factor_backtest_run', NULL, 3320, NULL, '1', 2, '0', NULL, '1', 'admin');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id) VALUES (1, 3310), (1, 3311), (1, 3320), (1, 3321), (1, 3322);

INSERT IGNORE INTO sys_job
    (job_id, job_name, job_group, job_type, class_name, method_name, cron_expression, misfire_policy,
     job_tenant_type, job_status, job_execute_status, create_by, create_time, remark)
VALUES
    (3301, '因子收盘采集', 'factor', '2', 'factorIngest', 'closeIngest', '0 0 21 * * ?', '3', '2', '2', '0',
     'admin', NOW(), '北京时间每日 21:00。由 factor 按交易日历判断开休市。');

INSERT IGNORE INTO sys_menu
    (menu_id, name, en_name, permission, path, parent_id, icon, visible, sort_order, keep_alive, embedded, menu_type, create_by)
VALUES
    (3330, '次日剧本', 'Scenario cards', NULL, '/factor/cards/index', 3300, 'ele-Document', '1', 3, '0', '0', '0', 'admin'),
    (3331, '查看次日剧本', 'View scenario cards', 'factor_card_view', NULL, 3330, NULL, '1', 1, '0', NULL, '1', 'admin'),
    (3340, '盘中提醒', 'Intraday signals', NULL, '/factor/signals/index', 3300, 'ele-Bell', '1', 4, '0', '0', '0', 'admin'),
    (3341, '查看盘中提醒', 'View intraday signals', 'factor_signal_view', NULL, 3340, NULL, '1', 1, '0', NULL, '1', 'admin');

INSERT IGNORE INTO sys_role_menu (role_id, menu_id) VALUES (1, 3330), (1, 3331), (1, 3340), (1, 3341);
