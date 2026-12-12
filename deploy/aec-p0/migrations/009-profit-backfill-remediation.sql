-- ============================================================
-- AEC P0-1 整改 · 隔离并清除虚假 backfill 利润版本（009）
-- 目标库：db_amazon  |  日期：2026-12-12  |  授权：负责人整改升级任务书 P0-1
-- 口径决策（负责人 2026-12-12 确认）："删除 + 重算 null"
--   - v2.0.0-p0-backfill 版本在采购成本/广告费/头程/财务费用缺失时按 0 计入，
--     产出 42%~64% 虚假毛利率，违反 NEEDS_DATA 红线（L4 独立复算 T1：12/12 实证）。
--   - v2.0.0-p0-needsdata 版本由 UniformProfitEngine 产出，缺成本返回 NULL，正确（T1b：20/20）。
--
-- 红线：
--   1. 先备份后操作：删除前把待删行完整落入备份表，可追溯、可回滚。
--   2. 只删虚假版本：仅 DELETE calc_version='v2.0.0-p0-backfill' 的行，
--      不触碰 needsdata / recalc 等可信版本，不删其他任何数据。
--   3. 幂等：重复执行时备份表用 INSERT IGNORE，DELETE 无匹配行即 0 影响，可重复运行。
--   4. 重算口径 NULL：删除后实际毛利由 Java recalculate 接口（UniformProfitEngine）
--      以 needsdata 版本重算产出——缺成本项返回 NULL（NEEDS_DATA），本脚本不伪造任何金额。
--
-- 影响分析（审计基线 2026-12-12，生产 db_amazon 只读）：
--   t_profit_result_v2 共 837 行，两套 calc_version 并存；
--   backfill 版本 12 个抽样全部为缺成本虚假 ACTUAL 利润；needsdata 版本 20/20 正确 NULL。
--   删除 backfill 后，利润中心 v2 仅剩 needsdata/recalc 可信版本，前端已默认按版本语义置顶。
--
-- 回滚：见文件末尾（从备份表恢复）。
-- ============================================================
USE `db_amazon`;

-- ------------------------------------------------------------
-- 1) 备份：建立/复用备份表，先完整留存待删的 backfill 行（幂等）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `t_profit_result_v2_bak_20261212` LIKE `t_profit_result_v2`;

INSERT IGNORE INTO `t_profit_result_v2_bak_20261212`
SELECT * FROM `t_profit_result_v2`
WHERE `calc_version` = 'v2.0.0-p0-backfill';

-- ------------------------------------------------------------
-- 2) 删除：清除虚假 backfill 版本行（幂等；重复执行 0 影响）
--    其余版本（needsdata / recalc）保留，含真实缺失标注与 NULL 毛利。
-- ------------------------------------------------------------
DELETE FROM `t_profit_result_v2`
WHERE `calc_version` = 'v2.0.0-p0-backfill';

-- ------------------------------------------------------------
-- 3) 校验查询（执行后手工核对）
--    期望：backfill 版本 remaining=0；needsdata 版本仍有行且 gross_margin 为 NULL。
-- SELECT
--   SUM(calc_version='v2.0.0-p0-backfill') AS backfill_remaining,
--   SUM(calc_version='v2.0.0-p0-needsdata') AS needsdata_rows,
--   SUM(calc_version='v2.0.0-p0-needsdata' AND gross_margin IS NULL) AS needsdata_null_margin
-- FROM t_profit_result_v2;
-- SELECT COUNT(*) AS backed_up FROM t_profit_result_v2_bak_20261212;
-- ------------------------------------------------------------

-- ------------------------------------------------------------
-- 回滚（仅在需要时手工执行，勿随迁移自动运行）：
--   INSERT IGNORE INTO t_profit_result_v2
--   SELECT * FROM t_profit_result_v2_bak_20261212;
-- ------------------------------------------------------------
