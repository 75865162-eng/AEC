-- ============================================================
-- 回滚 022-dq-exclude-amzngr-open-date-health.sql
-- 把 R7/R5 规则 SQL 恢复为 020 原始口径（去掉 amzn.gr 过滤），
-- 并从备份表恢复当时清除的 OPEN 问题。不碰任何商品主档业务数据。
-- ============================================================
SET NAMES utf8mb4;

-- 1) 恢复 R7 原始 SQL
UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT p.sku AS object_id, p.marketplaceid AS marketplace, p.asin AS asin, p.name AS current_value FROM db_amazon.t_product_info p WHERE p.sku IS NOT NULL AND p.sku <> '''' AND p.openDate IS NULL',
    count_sql = 'SELECT COUNT(*) FROM db_amazon.t_product_info WHERE sku IS NOT NULL AND sku <> '''' AND openDate IS NULL',
    evidence_sql = 'SELECT id,sku,asin,marketplaceid,name,openDate,createdate FROM db_amazon.t_product_info WHERE openDate IS NULL',
    updated_at = NOW()
WHERE rule_code = 'PRODUCT_OPEN_DATE_MISSING';

-- 2) 恢复 R5 原始 SQL
UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT h.sku AS object_id, h.marketplaceid AS marketplace, h.asin AS asin, h.health_status AS current_value FROM db_amazon.product_inventory_health h WHERE h.health_status = ''NEEDS_DATA'' OR h.data_enough = 0',
    count_sql = 'SELECT COUNT(*) FROM db_amazon.product_inventory_health WHERE health_status = ''NEEDS_DATA'' OR data_enough = 0',
    evidence_sql = 'SELECT sku,asin,marketplaceid,sales_month,fba_available,cover_days,health_status,data_enough,calc_version,calc_time FROM db_amazon.product_inventory_health WHERE health_status = ''NEEDS_DATA'' OR data_enough = 0',
    updated_at = NOW()
WHERE rule_code = 'INVENTORY_HEALTH_NEEDS_DATA';

-- 3) 从备份恢复被清除的 OPEN 问题（按 issue_key 去重，避免与重新扫描冲突）
INSERT INTO db_amazon.t_dq_issue
SELECT b.* FROM db_amazon.t_dq_issue_amzngr_bak_20261216 b
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_dq_issue i WHERE i.issue_key = b.issue_key);
