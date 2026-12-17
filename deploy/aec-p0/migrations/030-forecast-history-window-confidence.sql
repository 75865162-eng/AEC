-- ============================================================================
-- 需求预测置信度纳入"去年同窗口销量"——诊断展示 + 降级判定载体
-- 目标库：db_amazon
-- 用户口径（2026-12-17 定稿）：
--   ① 置信度诊断增加数据项来源：该产品去年同窗口(目标月+后续2月)销量；
--   ② 缺失不报错、不阻断补货（历史是增强项，不是必需项）；
--   ③ 当前窗口全齐 + 历史同窗口3个月齐全 → HIGH；缺任一月 → 降为 MEDIUM；
--      低基数/无目标月权重仍优先 LOW（更严）；
--   ④ 诊断弹窗展示3个月销量，缺失标红并给补录/排查方向。
-- 纪律：全部 ADD COLUMN IF NOT EXISTS 思维(MySQL8 用 information_schema 判重)，带 DEFAULT，
--       不改既有行语义；幂等可重复执行；回滚脚本 rollback-030-forecast-history-window-confidence.sql
-- ============================================================================
SET NAMES utf8mb4;

-- ---- R1: 预测表新增历史同窗口明细列（仅承载诊断与降级判定，不参与预测公式）----
SET @c1=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='product_demand_forecasts' AND COLUMN_NAME='hist_ref_months');
SET @s1=IF(@c1=0,
 'ALTER TABLE db_amazon.product_demand_forecasts ADD COLUMN hist_ref_months VARCHAR(32) DEFAULT NULL COMMENT ''去年同窗口参考月份(目标月+后2月,跨年滚次年),如 11,12,1'' AFTER data_enough',
 'SELECT 1');
PREPARE st FROM @s1; EXECUTE st; DEALLOCATE PREPARE st;

SET @c2=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='product_demand_forecasts' AND COLUMN_NAME='hist_month_qty');
SET @s2=IF(@c2=0,
 'ALTER TABLE db_amazon.product_demand_forecasts ADD COLUMN hist_month_qty VARCHAR(256) DEFAULT NULL COMMENT ''去年同窗口三月销量JSON,如 {"11":120,"12":95,"1":88};缺失月不含键'' AFTER hist_ref_months',
 'SELECT 1');
PREPARE st FROM @s2; EXECUTE st; DEALLOCATE PREPARE st;

SET @c3=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='product_demand_forecasts' AND COLUMN_NAME='hist_data_status');
SET @s3=IF(@c3=0,
 'ALTER TABLE db_amazon.product_demand_forecasts ADD COLUMN hist_data_status VARCHAR(32) DEFAULT ''NO_HISTORY'' COMMENT ''历史数据质量:VALID/PARTIAL_HISTORY/ZERO_HISTORY_UNVERIFIED/NO_HISTORY_SALES/NO_HISTORY(未启用或缺源)'' AFTER hist_month_qty',
 'SELECT 1');
PREPARE st FROM @s3; EXECUTE st; DEALLOCATE PREPARE st;

SET @c4=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='product_demand_forecasts' AND COLUMN_NAME='hist_complete');
SET @s4=IF(@c4=0,
 'ALTER TABLE db_amazon.product_demand_forecasts ADD COLUMN hist_complete TINYINT(1) DEFAULT 0 COMMENT ''去年同窗口三月是否齐全(缺任一月或为0=0)→置信度最多MEDIUM'' AFTER hist_data_status',
 'SELECT 1');
PREPARE st FROM @s4; EXECUTE st; DEALLOCATE PREPARE st;

SELECT '030-forecast-history-window-confidence applied' AS status;
