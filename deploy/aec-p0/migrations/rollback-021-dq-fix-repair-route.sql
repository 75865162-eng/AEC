-- ============================================================
-- rollback 021: 还原 repair_route 到旧路径（仅规则字段，不动业务数据）
-- 注意: 旧路径已失效，回滚后首页"去修复"会再次落到 404，仅在需要回退 021 时使用。
-- ============================================================
USE db_amazon;

UPDATE t_dq_rule
SET repair_route = '/amazon/profit/product-strategy'
WHERE rule_version = 'v1.0'
  AND rule_code IN ('TAG_NEEDS_DATA','STRATEGY_GOAL_MISSING')
  AND repair_route = '/erp/product/localproduct';

UPDATE t_dq_rule
SET repair_route = '/amazon/product/list'
WHERE rule_version = 'v1.0'
  AND rule_code IN ('PRODUCT_OPEN_DATE_MISSING','PRODUCT_KEY_MISSING')
  AND repair_route = '/erp/product/localproduct';

UPDATE t_dq_rule
SET repair_route = '/amazon/adv/advertReport'
WHERE rule_version = 'v1.0'
  AND rule_code IN ('AD_REPORT_DATA_MISSING','AD_REPORT_STALE')
  AND repair_route = '/amazon/a/download';

UPDATE t_dq_rule
SET repair_route = '/amazon/profit/profitCenter'
WHERE rule_version = 'v1.0'
  AND rule_code IN ('PROFIT_COST_MISSING','PROFIT_DATA_INCOMPLETE')
  AND repair_route = '/amazon/profit/v2';

UPDATE t_dq_rule
SET repair_route = '/amazon/profit/seasonality'
WHERE rule_version = 'v1.0'
  AND rule_code = 'SEASON_WEIGHT_RANGE'
  AND repair_route = '/amazon/sales/replenish3';

SELECT rule_code, repair_route FROM t_dq_rule ORDER BY rule_code;
