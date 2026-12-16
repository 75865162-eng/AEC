-- ============================================================================
-- 补货战略升级 P1+P2：统一季节来源(W1~W12) + 历史同期销量叠加层
-- 目标库：db_amazon
-- 依据：v2.0《历史同期销售权重 + 标签策略 + 智能补货计算 + 前端溯源》
-- 口径（用户 2026-12-17 定稿）：
--   ① 当前已算结果 P0 = 基础日均 × 系统季节指数(§4.3)
--   ② 历史叠加层 histCoef = clamp(1 + (histIndex − sysIndex) × α, 0.70, 1.30), α=0.20
--   ③ 理想系数 g = 生命周期/经营目标(后续阶段)
--   最终预测日均 = P0 × histCoef × g；三层各乘一次，不约分不重复
-- 纪律：
--   1. 全部 ADD COLUMN IF NOT EXISTS 思维(MySQL8 用 information_schema 判重)，带 DEFAULT，不改既有行
--   2. 历史数据缺失/异常 → histCoef=1.00 + 状态标记，不影响原公式
--   3. 幂等可重复执行；回滚脚本 rollback-022-replenish-history-weight.sql
-- ============================================================================
SET NAMES utf8mb4;

-- ---- R1: 结果表新增历史系数与溯源列 ----
SET @c1=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='hist_coef');
SET @s1=IF(@c1=0,
 'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN hist_coef DECIMAL(6,4) DEFAULT 1.0000 COMMENT ''历史叠加系数=clamp(1+(历史指数−系统指数)×α,0.7,1.3);无数据=1.0000'' AFTER forecast_month_sales',
 'SELECT 1');
PREPARE st FROM @s1; EXECUTE st; DEALLOCATE PREPARE st;

SET @c2=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='hist_index');
SET @s2=IF(@c2=0,
 'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN hist_index DECIMAL(10,4) DEFAULT NULL COMMENT ''历史季节指数=去年目标窗口日均÷去年全年日均'' AFTER hist_coef',
 'SELECT 1');
PREPARE st FROM @s2; EXECUTE st; DEALLOCATE PREPARE st;

SET @c3=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='sys_index');
SET @s3=IF(@c3=0,
 'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN sys_index DECIMAL(10,4) DEFAULT NULL COMMENT ''系统季节指数(§4.3)=窗口加权权重÷全年加权权重'' AFTER hist_index',
 'SELECT 1');
PREPARE st FROM @s3; EXECUTE st; DEALLOCATE PREPARE st;

SET @c4=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='history_data_status');
SET @s4=IF(@c4=0,
 'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN history_data_status VARCHAR(32) DEFAULT ''NO_HISTORY'' COMMENT ''历史数据质量: VALID/PARTIAL_HISTORY/ZERO_HISTORY_UNVERIFIED/NO_HISTORY_SALES/SKU_NOT_COMPARABLE/CROSS_SHOP_MISMATCH/MARKETPLACE_MISMATCH/STOCKOUT_STATUS_UNKNOWN/NO_HISTORY'' AFTER sys_index',
 'SELECT 1');
PREPARE st FROM @s4; EXECUTE st; DEALLOCATE PREPARE st;

SET @c5=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='history_detail');
SET @s5=IF(@c5=0,
 'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN history_detail JSON DEFAULT NULL COMMENT ''历史系数溯源JSON:参考月份/各月销量/全年销量/指数/系数/匹配依据/算法版本'' AFTER history_data_status',
 'SELECT 1');
PREPARE st FROM @s5; EXECUTE st; DEALLOCATE PREPARE st;

SET @c6=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='calc_version');
SET @s6=IF(@c6=0,
 'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN calc_version VARCHAR(40) DEFAULT NULL COMMENT ''补货计算引擎版本(溯源)'' AFTER history_detail',
 'SELECT 1');
PREPARE st FROM @s6; EXECUTE st; DEALLOCATE PREPARE st;

-- ---- R2: 配置表新增历史权重配置项（全部带默认值，不改既有行）----
SET @c7=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_config' AND COLUMN_NAME='season_source');
SET @s7=IF(@c7=0,
 'ALTER TABLE db_amazon.t_replenish_config ADD COLUMN season_source VARCHAR(16) DEFAULT ''W12'' COMMENT ''季节唯一来源: W12=product_seasonality_weights.w1~w12 / WORKBOOK=旧工作簿档位'' AFTER season_intensity',
 'SELECT 1');
PREPARE st FROM @s7; EXECUTE st; DEALLOCATE PREPARE st;

SET @c8=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_config' AND COLUMN_NAME='history_weight_enabled');
SET @s8=IF(@c8=0,
 'ALTER TABLE db_amazon.t_replenish_config ADD COLUMN history_weight_enabled BIT(1) NOT NULL DEFAULT b''0'' COMMENT ''是否启用历史同期销量叠加层:0关闭(默认不影响) 1启用'' AFTER season_source',
 'SELECT 1');
PREPARE st FROM @s8; EXECUTE st; DEALLOCATE PREPARE st;

SET @c9=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_config' AND COLUMN_NAME='hist_influence_weight');
SET @s9=IF(@c9=0,
 'ALTER TABLE db_amazon.t_replenish_config ADD COLUMN hist_influence_weight DECIMAL(4,2) NOT NULL DEFAULT 0.20 COMMENT ''历史影响系数α,默认0.20;histCoef=clamp(1+(hist−sys)×α,0.7,1.3)'' AFTER history_weight_enabled',
 'SELECT 1');
PREPARE st FROM @s9; EXECUTE st; DEALLOCATE PREPARE st;

SET @c10=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_config' AND COLUMN_NAME='hist_window_months');
SET @s10=IF(@c10=0,
 'ALTER TABLE db_amazon.t_replenish_config ADD COLUMN hist_window_months INT NOT NULL DEFAULT 3 COMMENT ''历史参考窗口月数(当前月+后续N-1月),默认3'' AFTER hist_influence_weight',
 'SELECT 1');
PREPARE st FROM @s10; EXECUTE st; DEALLOCATE PREPARE st;

SELECT '022-replenish-history-weight applied' AS status;
