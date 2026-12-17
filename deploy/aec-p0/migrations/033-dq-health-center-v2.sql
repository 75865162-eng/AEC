-- DHC 首页工作台 2.0 Phase 0（止血）
-- ============================================================
-- 内容：
--   1) 新增扫描会话表 t_dq_scan_run、规则级扫描日志 t_dq_scan_rule_log（A3：每天定时可验收）
--   2) t_dq_issue 增列 last_seen_run_id / resolved_at / resolved_by / close_reason（A1：自动闭环）
--   3) 修复任务 297 链路刷新 path 为 GET 端点 refresh-scheduled（A2：每日 04:35 不再 405）
--   4) 新增小时级看门狗任务 AEC-DQ-WATCHDOG（扫描停更 > 26h 自动生成 P0 问题）
-- 幂等：全部按 information_schema / NOT EXISTS 判定，可重复执行。
-- 回滚：migrations/rollback-033-dq-health-center-v2.sql（不删数据，仅回退任务与新增列视需要）。
SET NAMES utf8mb4;

-- 1) 扫描运行会话表：每次扫描一行（DAILY / MANUAL / INCREMENTAL / VERIFY）
CREATE TABLE IF NOT EXISTS db_amazon.t_dq_scan_run (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `run_type` VARCHAR(16) NOT NULL COMMENT 'DAILY/MANUAL/INCREMENTAL/VERIFY',
  `trigger_source` VARCHAR(32) DEFAULT NULL COMMENT 'TIMER/MANUAL/...',
  `status` VARCHAR(16) NOT NULL COMMENT 'RUNNING/SUCCESS/PARTIAL/FAILED',
  `started_at` DATETIME DEFAULT NULL,
  `finished_at` DATETIME DEFAULT NULL,
  `duration_ms` INT DEFAULT NULL,
  `rules_total` INT DEFAULT NULL,
  `rules_success` INT DEFAULT NULL,
  `rules_failed` INT DEFAULT NULL,
  `issues_found` INT DEFAULT NULL,
  `issues_opened` INT DEFAULT NULL,
  `issues_closed` INT DEFAULT NULL,
  `error_message` VARCHAR(1000) DEFAULT NULL,
  `created_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_status_started` (`status`,`started_at`),
  KEY `idx_started` (`started_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='DHC扫描运行记录';

-- 2) 规则级扫描日志
CREATE TABLE IF NOT EXISTS db_amazon.t_dq_scan_rule_log (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `run_id` BIGINT UNSIGNED NOT NULL COMMENT 't_dq_scan_run.id',
  `rule_code` VARCHAR(64) NOT NULL,
  `status` VARCHAR(16) NOT NULL COMMENT 'SUCCESS/FAILED/SKIPPED',
  `found_count` INT DEFAULT NULL,
  `elapsed_ms` INT DEFAULT NULL,
  `error_message` VARCHAR(1000) DEFAULT NULL,
  `created_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_run` (`run_id`),
  KEY `idx_rule_created` (`rule_code`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='DHC规则级扫描日志';

-- 3) t_dq_issue 增列（幂等：按 information_schema 判定）
SET @c1 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_dq_issue' AND COLUMN_NAME='last_seen_run_id');
SET @ddl1 = IF(@c1=0,
  'ALTER TABLE db_amazon.t_dq_issue ADD COLUMN `last_seen_run_id` BIGINT UNSIGNED NULL COMMENT ''最近一次命中的扫描 run id'' AFTER last_detected_at',
  'SELECT 1');
PREPARE s FROM @ddl1; EXECUTE s; DEALLOCATE PREPARE s;

SET @c2 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_dq_issue' AND COLUMN_NAME='resolved_at');
SET @ddl2 = IF(@c2=0,
  'ALTER TABLE db_amazon.t_dq_issue ADD COLUMN `resolved_at` DATETIME NULL COMMENT ''闭环时间'' AFTER last_verified_at',
  'SELECT 1');
PREPARE s FROM @ddl2; EXECUTE s; DEALLOCATE PREPARE s;

SET @c3 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_dq_issue' AND COLUMN_NAME='resolved_by');
SET @ddl3 = IF(@c3=0,
  'ALTER TABLE db_amazon.t_dq_issue ADD COLUMN `resolved_by` VARCHAR(64) NULL COMMENT ''闭环人（AUTO=扫描自动，或补录登录账号）'' AFTER resolved_at',
  'SELECT 1');
PREPARE s FROM @ddl3; EXECUTE s; DEALLOCATE PREPARE s;

SET @c4 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_dq_issue' AND COLUMN_NAME='close_reason');
SET @ddl4 = IF(@c4=0,
  'ALTER TABLE db_amazon.t_dq_issue ADD COLUMN `close_reason` VARCHAR(32) NULL COMMENT ''AUTO_FIXED/VERIFIED/MANUAL'' AFTER resolved_by',
  'SELECT 1');
PREPARE s FROM @ddl4; EXECUTE s; DEALLOCATE PREPARE s;

-- 4) 结算用索引（rule_code + last_seen_run_id），幂等
SET @i1 = (SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_dq_issue' AND INDEX_NAME='idx_rule_seen_run');
SET @ddl5 = IF(@i1=0,
  'ALTER TABLE db_amazon.t_dq_issue ADD KEY `idx_rule_seen_run` (`rule_code`,`last_seen_run_id`)',
  'SELECT 1');
PREPARE s FROM @ddl5; EXECUTE s; DEALLOCATE PREPARE s;

-- 5) 修复链路刷新定时任务 path（原 /sync-chain/refresh 为 POST，调度器只发 GET → 每日 405）
UPDATE db_admin.t_sys_quartz_task
   SET path = 'http://127.0.0.1:8080/amazon/api/v1/dq/sync-chain/refresh-scheduled'
 WHERE name = 'AEC-DQ-SYNCCHAIN-DAILY';

-- 6) 小时级看门狗：扫描停更 > 26h 生成 P0 问题，恢复后自动闭环
INSERT INTO db_admin.t_sys_quartz_task
  (`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 'AEC-DQ-WATCHDOG', 'aec-sync', '#', 3,
       'DHC 扫描看门狗(每小时): 停更>26h生成SCAN_STALE P0问题, 恢复自动闭环',
       '0 5 * * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/dq/watchdog', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-DQ-WATCHDOG');

SELECT '=== DHC Phase0 migration applied (idempotent) ===' AS result;
