-- ============================================================================
-- 回滚 020-dq-cover-needsdata-gaps.sql
-- 只删除本次新增的 8 条 DQ 规则定义，不碰任何业务表、不碰已有 issue 证据。
-- 回滚后定时/人工扫描将不再生成这 8 类问题（存量 issue 仍在，可按需手工关闭）。
-- ============================================================================
DELETE FROM db_amazon.t_dq_rule
WHERE rule_version = 'v1.0'
  AND rule_code IN (
    'TAG_NEEDS_DATA',
    'SEASON_WEIGHT_MISSING',
    'REPLENISH_SALES_MISSING',
    'FORECAST_NO_BASE',
    'INVENTORY_HEALTH_NEEDS_DATA',
    'STRATEGY_GOAL_MISSING',
    'PRODUCT_OPEN_DATE_MISSING',
    'AD_REPORT_DATA_MISSING'
  );

SELECT '=== rollback 020 done; remaining rules: ===' AS result;
SELECT rule_code, enabled FROM db_amazon.t_dq_rule ORDER BY rule_code;
