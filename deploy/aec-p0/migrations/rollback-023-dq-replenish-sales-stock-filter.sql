-- 回滚 023：R3 补货销量基准缺失 规则 SQL 恢复为"无库存过滤"的原始口径 + 恢复被清除的 OPEN 问题
-- 执行前请确认不再需要新口径；回滚后下次扫描会重新把无货 SKU 扫上首页。
SET NAMES utf8mb4;

-- 1) 恢复 R3 三条 SQL（与 020 源文件原始口径一致）与 remark
UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT r.sku AS object_id, r.marketplaceid AS marketplace, r.asin AS asin, CAST(r.sales_month AS CHAR) AS current_value FROM db_amazon.t_replenish_result r WHERE r.sku IS NOT NULL AND r.sku <> '''' AND (r.sales_month IS NULL OR r.sales_month = 0)',
    count_sql = 'SELECT COUNT(*) FROM db_amazon.t_replenish_result WHERE sku IS NOT NULL AND sku <> '''' AND (sales_month IS NULL OR sales_month = 0)',
    evidence_sql = 'SELECT sku,asin,marketplaceid,sales_month,avg_sales,cover_days,data_enough FROM db_amazon.t_replenish_result WHERE sales_month IS NULL OR sales_month = 0',
    remark = 'DemandForecastEngine/ReplenishAdviceEngine: 无有效月销量基准->整行NEEDS_DATA,forecast/suggest_qty留NULL不补零;补录方向:核对订单/销量报表同步',
    updated_at = NOW()
WHERE rule_code = 'REPLENISH_SALES_MISSING';

-- 2) 恢复被清除的 OPEN 问题（仅恢复备份中当前已不存在、且仍无库存的；避免与扫描新生成的重复）
INSERT INTO db_amazon.t_dq_issue
SELECT b.* FROM db_amazon.t_dq_issue_r3_nostock_bak_20261217 b
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_dq_issue i WHERE i.issue_key = b.issue_key);

SELECT 'R3_OPEN_after_rollback' AS item, COUNT(*) AS cnt
FROM db_amazon.t_dq_issue WHERE rule_code='REPLENISH_SALES_MISSING' AND issue_status='OPEN';
SELECT '=== rollback-023 done ===' AS result;
