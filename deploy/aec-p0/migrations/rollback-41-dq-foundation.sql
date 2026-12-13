-- ============================================================================
-- 回滚 AEC DHC P0-1 基础设施（41-dq-foundation.sql）
-- 仅删除本中心新建的 5 张表，不触碰任何业务数据表。
-- 放置位置：migrations/（不会被 migrate.sh 自动执行；需人工显式调用）。
-- 注意：DROP 前请确认监测数据无需保留；生产执行需人工授权。
-- ============================================================================
SET NAMES utf8mb4;

DROP TABLE IF EXISTS db_amazon.t_dq_rule;
DROP TABLE IF EXISTS db_amazon.t_dq_sync_chain;
DROP TABLE IF EXISTS db_amazon.t_dq_formula_dict;
DROP TABLE IF EXISTS db_amazon.t_dq_issue_evidence;
DROP TABLE IF EXISTS db_amazon.t_dq_issue;

-- 说明：schema_migrations 中 41-dq-foundation.sql 的记录如需清理，按实际版本名单独 DELETE；
--       本脚本不擅自删除迁移记录，以免与 migrate.sh 幂等机制冲突（人工判断）。
SELECT '=== DHC P0-1 rollback done ===' AS result;
