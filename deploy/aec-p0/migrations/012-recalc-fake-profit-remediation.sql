-- ============================================================
-- AEC 经营计算整改 · 清除 recalc 虚假利润版本（012）
-- 目标库：db_amazon  |  日期：2026-12-12
-- 授权：AEC ERP 终极生产上线任务书 P0 / D1 红线；负责人决策「批准删除，不备份」
-- 背景（本轮终极上线只读核查新发现）：
--   上一轮(009)仅删除了 v2.0.0-p0-backfill，误判 v2.0.0-p0-recalc 为可信版本并保留。
--   本轮独立复算实证：recalc 279 行中 采购成本/头程物流/财务费用 100% 为 NULL，
--   missing_items 明确标注 4 项必需成本缺失（广告推广费;产品采购成本;头程物流费;财务费用），
--   却有 241 行产出毛利（采样 SKU 8X-3Z27-8K25：收入24.99-平台费3.75-仓储5.22-其余按0=16.02，
--   毛利率 64.11%），与 backfill 完全同质——违反 D1「缺失必需成本→NEEDS_DATA，不补零」红线。
--   50 SKU 独立复算：50/50 全部 D1 违规（见 outputs/AEC-50SKU独立复算证据-20261212.json）。
--
-- 为什么可以安全删除（负责人已据此批准不备份）：
--   1. v2.0.0-p0-needsdata 版本覆盖同样 279 行 / 160 个 SKU，且全部 279 行毛利为 NULL（正确 NEEDS_DATA），
--      删除 recalc 不丢失任何可信数据；可信实际毛利由 Java recalculate 以 needsdata 口径重算产出。
--   2. recalc 全部为"缺成本按0算"的虚假派生值，无任何业务价值；原始数据（订单/结算/库存）在其它表，未触碰。
--   3. 迁移前对账 SELECT 与已导出的真实样本证据(outputs/recalc_input_tsv)已留存，可追溯。
--
-- 红线遵守：
--   - 只删虚假版本：仅 DELETE calc_version='v2.0.0-p0-recalc'，不触碰 needsdata 及原始数据。
--   - 幂等：DELETE 无匹配行即 0 影响，可重复执行、可断点续跑。
--   - 可对账：脚本含迁移前后数量对账 SELECT。
--   - 不删订单/结算/库存原始记录：本脚本仅操作派生利润结果表 t_profit_result_v2。
-- 配套代码层：ProfitV2ServiceImpl 已把 recalc 加入 UNTRUSTED_CALC_VERSIONS，API 默认查询不再返回该版本。
-- ============================================================
USE `db_amazon`;

-- 0) 迁移前对账：确认虚假规模（期望 recalc=279，其中带毛利=241）
SELECT
  COUNT(*) AS recalc_rows,
  SUM(gross_margin IS NOT NULL) AS fake_margin_rows,
  SUM(missing_items IS NOT NULL AND missing_items <> '' AND gross_margin IS NOT NULL) AS missing_but_has_margin
FROM `t_profit_result_v2`
WHERE `calc_version` = 'v2.0.0-p0-recalc';

-- 1) 删除 recalc 虚假版本行（幂等；按负责人指令不建备份表，删除前对账见步骤0，证据见 50SKU 复算 JSON）
DELETE FROM `t_profit_result_v2`
WHERE `calc_version` = 'v2.0.0-p0-recalc';

-- 2) 迁移后对账：recalc 应为 0；needsdata 可信版本完好 279 行
SELECT
  (SELECT COUNT(*) FROM `t_profit_result_v2` WHERE `calc_version` = 'v2.0.0-p0-recalc') AS recalc_after,
  (SELECT COUNT(*) FROM `t_profit_result_v2` WHERE `calc_version` = 'v2.0.0-p0-needsdata') AS needsdata_after;
-- ============================================================
