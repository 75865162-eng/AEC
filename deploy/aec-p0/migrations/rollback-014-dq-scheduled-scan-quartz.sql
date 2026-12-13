-- 回滚：DHC P0-7 定时扫描 + 链路快照派生
-- 撤销 014-dq-scheduled-scan-quartz.sql 注册的 Quartz 任务；按需移除 sync_key 列。
-- 只删除调度与 DHC 监测表结构，不触碰任何业务数据。
-- 执行后重启 admin 触发 refreshTask() 使移除生效。
SET NAMES utf8mb4;

DELETE FROM db_admin.t_sys_quartz_task
WHERE name IN ('AEC-DQ-SCAN-DAILY','AEC-DQ-SYNCCHAIN-DAILY');

-- 可选：移除 sync_key 唯一键与列（会丢失链路快照幂等键，但保留其余链路历史数据）
-- 注意：移除列前请确认不再需要 t_dq_sync_chain 的 upsert 幂等能力。
-- SET @idx_exists = (SELECT COUNT(*) FROM information_schema.STATISTICS
--   WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_dq_sync_chain' AND INDEX_NAME='uk_sync_key');
-- SET @ddl = IF(@idx_exists>0,
--   'ALTER TABLE db_amazon.t_dq_sync_chain DROP INDEX uk_sync_key, DROP COLUMN sync_key', 'SELECT 1');
-- PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 校验：执行后应查询到 0 行
-- SELECT COUNT(*) FROM db_admin.t_sys_quartz_task WHERE name LIKE 'AEC-DQ-%-DAILY';
