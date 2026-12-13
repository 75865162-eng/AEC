-- DHC P0-7 定时扫描 + 链路快照派生（受控手动执行，不随自动部署注册）
-- ============================================================
-- 用途：
--   1) 给 t_dq_sync_chain 增加幂等键 sync_key（唯一索引），供链路快照 upsert 去重；
--   2) 注册每日低峰定时任务：全量只读扫描 + 从真实报表请求记录派生链路快照。
-- 安全：
--   - 扫描端点 /amazon/api/v1/dq/scan-scheduled 强制全规则只读，不写业务数据；
--   - 链路派生 /amazon/api/v1/dq/sync-chain/refresh 只读 t_report_requestrecord，
--     分段计数保持 NULL 不反推（G-NO-FAKE）；
--   - 两个端点都是 GET 供 SchedulerApiUtil 调用（带 jsessionid 鉴权）。
-- 为什么放 migrations/：受控变更，需人工核对 id 与时段后手动执行，不进 mysql-init 自动链路。
-- 执行前必做：
--   1) SELECT MAX(id) FROM db_admin.t_sys_quartz_task; 确认 296/297 未被占用（冲突则改 max+1）。
--   2) 执行后重启 admin 触发 refreshTask() 才加载新任务。
-- 时段：每日 04:25（扫描）/04:35（链路派生），错开 04:10 P4 影子决策、03:30 利润重算。
-- 幂等：任务按 name 判重；加列按 information_schema 判定；重复执行不报错、不新增。
-- 回滚：执行 rollback-014-dq-scheduled-scan-quartz.sql。
SET NAMES utf8mb4;

-- 1) t_dq_sync_chain 增加 sync_key 唯一键（MySQL 不支持 ADD COLUMN IF NOT EXISTS，用 information_schema 判定）
SET @col_exists = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_dq_sync_chain' AND COLUMN_NAME='sync_key');
SET @ddl = IF(@col_exists=0,
  'ALTER TABLE db_amazon.t_dq_sync_chain ADD COLUMN sync_key VARCHAR(64) NULL COMMENT ''链路快照幂等键 MD5(reporttype|seller|market|reqId)'' AFTER id, ADD UNIQUE KEY uk_sync_key (sync_key)',
  'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) 每日全量只读扫描（低峰 04:25）
INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 296, 'AEC-DQ-SCAN-DAILY', 'aec-sync', '#', 3,
       'DHC daily read-only scan 0425 no writes',
       '0 25 4 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/dq/scan-scheduled', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-DQ-SCAN-DAILY');

-- 3) 每日链路快照派生（低峰 04:35）
INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 297, 'AEC-DQ-SYNCCHAIN-DAILY', 'aec-sync', '#', 3,
       'DHC daily sync-chain snapshot 0435',
       '0 35 4 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/dq/sync-chain/refresh', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-DQ-SYNCCHAIN-DAILY');

SELECT '=== DHC P0-7 migration applied (idempotent) ===' AS result;
