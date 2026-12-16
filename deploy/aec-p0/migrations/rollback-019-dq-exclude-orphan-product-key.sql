-- 回滚 019-dq-exclude-orphan-product-key.sql
-- 1) 恢复 PRODUCT_KEY_MISSING 检测口径到 44 版本（全空也命中）
-- 2) 从备份表恢复被清除的 34 条 OPEN 孤儿问题（按 issue_key 去重，避免重复插入）
-- 注意：不修改任何商品主档业务数据。
SET NAMES utf8mb4;

UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT sku AS object_id, asin AS asin, marketplaceid AS marketplace FROM db_amazon.t_product_info WHERE sku IS NULL OR sku = '''' OR asin IS NULL OR asin = '''' OR marketplaceid IS NULL OR marketplaceid = ''''',
    updated_at = NOW()
WHERE rule_code = 'PRODUCT_KEY_MISSING';

INSERT INTO db_amazon.t_dq_issue (
    issue_key, rule_code, rule_version, tenant_id, seller_account_id, marketplace, domain_code,
    object_type, object_id, asin, field_code, issue_type, severity, issue_status,
    issue_title, issue_description, current_value, expected_value, affected_count,
    affected_amount, currency, first_detected_at, last_detected_at, last_verified_at,
    recurrence_count, assigned_user_id, repair_route, created_at
)
SELECT
    b.issue_key, b.rule_code, b.rule_version, b.tenant_id, b.seller_account_id, b.marketplace, b.domain_code,
    b.object_type, b.object_id, b.asin, b.field_code, b.issue_type, b.severity, b.issue_status,
    b.issue_title, b.issue_description, b.current_value, b.expected_value, b.affected_count,
    b.affected_amount, b.currency, b.first_detected_at, b.last_detected_at, b.last_verified_at,
    b.recurrence_count, b.assigned_user_id, b.repair_route, b.created_at
FROM db_amazon.t_dq_issue_orphan_bak_20261216 b
WHERE NOT EXISTS (SELECT 1 FROM db_amazon.t_dq_issue d WHERE d.issue_key = b.issue_key);

SELECT 'restored_rows' AS item,
       (SELECT COUNT(*) FROM db_amazon.t_dq_issue_orphan_bak_20261216) AS backup_cnt,
       (SELECT COUNT(*) FROM db_amazon.t_dq_issue WHERE rule_code='PRODUCT_KEY_MISSING' AND issue_status='OPEN') AS open_now;

SELECT '=== rollback-019 applied ===' AS result;
