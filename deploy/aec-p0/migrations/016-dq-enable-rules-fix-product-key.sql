-- DHC 四条规则启用 + PRODUCT_KEY_MISSING 检测口径修正（受控手动执行，不进自动链路）
-- ============================================================
-- 背景（2026-12-13 生产真实数据）：
--   1) 四条规则此前全部 enabled=0，定时扫描空跑，用户要求全部启用；
--   2) PRODUCT_KEY_MISSING 原 check_sql 使用 sku AS object_id，但生产命中 1021 行的
--      sku/asin/marketplaceid 全为 NULL：
--        - object_id=NULL 触发 DqDetectEngine NPE（已由代码修复空值防御）；
--        - 补录服务按 Long.valueOf(object_id) 定位 t_product_info.id，NULL 无法定位；
--        - 1021 行聚合成同一 issue_key，无法做到"填一条少一条"。
--      故改为 id AS object_id：每条缺失商品成为独立问题，补录按真实主键定位，
--      补齐后该行不再命中规则，问题不再复发，未闭环计数真实递减。
-- 幂等：UPDATE 常量值，重复执行结果一致；enabled=1 重复执行无副作用。
-- 安全：仅改 t_dq_rule 规则定义与开关，不改任何业务数据；检测 SQL 仍为只读 SELECT。
-- 回滚：执行 rollback-016-dq-enable-rules-fix-product-key.sql。
SET NAMES utf8mb4;

-- 1) 修正 PRODUCT_KEY_MISSING 检测口径：object_id 用真实主键 id；current_value 展示商品名便于人工补录
UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT id AS object_id, marketplaceid AS marketplace, name AS current_value FROM db_amazon.t_product_info WHERE sku IS NULL OR sku = '''' OR asin IS NULL OR asin = '''' OR marketplaceid IS NULL OR marketplaceid = ''''',
    updated_at = NOW()
WHERE rule_code = 'PRODUCT_KEY_MISSING' AND rule_version = 'v1.0';

-- 2) 启用四条规则
UPDATE db_amazon.t_dq_rule
SET enabled = 1, updated_at = NOW()
WHERE rule_code IN ('PRODUCT_KEY_MISSING','PROFIT_COST_MISSING','SEASON_WEIGHT_RANGE','AD_REPORT_STALE');

-- 3) 校验输出
SELECT rule_code, enabled, LEFT(check_sql, 80) AS sql_head
FROM db_amazon.t_dq_rule
WHERE rule_code IN ('PRODUCT_KEY_MISSING','PROFIT_COST_MISSING','SEASON_WEIGHT_RANGE','AD_REPORT_STALE')
ORDER BY rule_code;

SELECT '=== DHC enable-4-rules + fix-product-key applied ===' AS result;
