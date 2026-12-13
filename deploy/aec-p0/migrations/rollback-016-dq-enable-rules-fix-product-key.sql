-- 回滚 016：恢复 PRODUCT_KEY_MISSING 原检测口径 + 四条规则停用
-- 仅在需要撤销本次启用时手动执行。
SET NAMES utf8mb4;

UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT sku AS object_id, marketplaceid AS marketplace FROM db_amazon.t_product_info WHERE sku IS NULL OR sku = '''' OR asin IS NULL OR asin = '''' OR marketplaceid IS NULL OR marketplaceid = ''''',
    updated_at = NOW()
WHERE rule_code = 'PRODUCT_KEY_MISSING' AND rule_version = 'v1.0';

UPDATE db_amazon.t_dq_rule
SET enabled = 0, updated_at = NOW()
WHERE rule_code IN ('PRODUCT_KEY_MISSING','PROFIT_COST_MISSING','SEASON_WEIGHT_RANGE','AD_REPORT_STALE');

SELECT '=== DHC 016 rolled back ===' AS result;
