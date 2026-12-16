-- DHC：R7 商品上架日期 / R5 库存健康 规则排除 amzn.gr 残留 + 清除相关 OPEN 问题（受控手动执行，不进自动链路）
-- ============================================================
-- 背景（2026-12-16 生产只读审计）：
--   020 新增的 R7(PRODUCT_OPEN_DATE_MISSING) / R5(INVENTORY_HEALTH_NEEDS_DATA)
--   两条规则的 check_sql 未过滤 amzn.gr. 开头的虚拟物流 SKU。
--   生产 t_product_info 中 openDate 缺失 631 条，其中 221 条为 amzn.gr. 残留
--   （长期规则「永不入库」，但历史未删净），被 R7 扫成 P2 问题顶在首页。
--   用户决定：保留 R7 扫描（真实缺日期仍要报），但排除 amzn.gr；残留数据直接删。
--
-- 处置（受控手动执行，缺一不可）：
--   1) 修正 R7/R5 的 check_sql / count_sql / evidence_sql，加 amzn.gr. 过滤
--      （大小写不敏感，sku/asin 双字段），防止定时扫描再次把残留扫上首页。
--   2) 清除这两类规则下已生成的 amzn.gr. OPEN 问题；删除前备份到时间戳 _bak 表，可回滚。
--   3) 不改任何商品主档业务数据；检测 SQL 仍为只读 SELECT。
--
-- 幂等：规则 SQL 为常量 UPDATE；备份表 IF NOT EXISTS；DELETE 重复执行影响 0 行。
-- 回滚：执行 rollback-022-dq-exclude-amzngr-open-date-health.sql。
SET NAMES utf8mb4;

-- 0) 前置核对：R7/R5 当前 OPEN 问题中 amzn.gr 数量
SELECT 'R7_OPEN_amzngr_before' AS item, COUNT(*) AS c
FROM db_amazon.t_dq_issue
WHERE rule_code = 'PRODUCT_OPEN_DATE_MISSING' AND issue_status = 'OPEN'
  AND (LOWER(object_id) LIKE 'amzn.gr.%' OR LOWER(asin) LIKE 'amzn.gr.%');
SELECT 'R5_OPEN_amzngr_before' AS item, COUNT(*) AS c
FROM db_amazon.t_dq_issue
WHERE rule_code = 'INVENTORY_HEALTH_NEEDS_DATA' AND issue_status = 'OPEN'
  AND (LOWER(object_id) LIKE 'amzn.gr.%' OR LOWER(asin) LIKE 'amzn.gr.%');

-- 1) 备份将被清除的 amzn.gr OPEN 问题（幂等，保留原始记录供回滚/审计）
CREATE TABLE IF NOT EXISTS db_amazon.t_dq_issue_amzngr_bak_20261216 AS
SELECT * FROM db_amazon.t_dq_issue
WHERE rule_code IN ('PRODUCT_OPEN_DATE_MISSING','INVENTORY_HEALTH_NEEDS_DATA')
  AND issue_status = 'OPEN'
  AND (LOWER(object_id) LIKE 'amzn.gr.%' OR LOWER(asin) LIKE 'amzn.gr.%');

-- 2) 修正 R7 三条 SQL：排除 amzn.gr.（与 020 源文件保持一致）
UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT p.sku AS object_id, p.marketplaceid AS marketplace, p.asin AS asin, p.name AS current_value FROM db_amazon.t_product_info p WHERE p.sku IS NOT NULL AND p.sku <> '''' AND p.openDate IS NULL AND LOWER(p.sku) NOT LIKE ''amzn.gr.%'' AND (p.asin IS NULL OR LOWER(p.asin) NOT LIKE ''amzn.gr.%'') /* EXCL_AMZNGR_20261216 */',
    count_sql = 'SELECT COUNT(*) FROM db_amazon.t_product_info WHERE sku IS NOT NULL AND sku <> '''' AND openDate IS NULL AND LOWER(sku) NOT LIKE ''amzn.gr.%'' AND (asin IS NULL OR LOWER(asin) NOT LIKE ''amzn.gr.%'')',
    evidence_sql = 'SELECT id,sku,asin,marketplaceid,name,openDate,createdate FROM db_amazon.t_product_info WHERE openDate IS NULL AND LOWER(sku) NOT LIKE ''amzn.gr.%'' AND (asin IS NULL OR LOWER(asin) NOT LIKE ''amzn.gr.%'')',
    updated_at = NOW()
WHERE rule_code = 'PRODUCT_OPEN_DATE_MISSING';

-- 3) 修正 R5 三条 SQL：排除 amzn.gr.
UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT h.sku AS object_id, h.marketplaceid AS marketplace, h.asin AS asin, h.health_status AS current_value FROM db_amazon.product_inventory_health h WHERE (h.health_status = ''NEEDS_DATA'' OR h.data_enough = 0) AND h.sku NOT LIKE ''amzn.gr.%'' AND (h.asin IS NULL OR h.asin NOT LIKE ''amzn.gr.%'') /* EXCL_AMZNGR_20261216 */',
    count_sql = 'SELECT COUNT(*) FROM db_amazon.product_inventory_health WHERE (health_status = ''NEEDS_DATA'' OR data_enough = 0) AND sku NOT LIKE ''amzn.gr.%'' AND (asin IS NULL OR asin NOT LIKE ''amzn.gr.%'')',
    evidence_sql = 'SELECT sku,asin,marketplaceid,sales_month,fba_available,cover_days,health_status,data_enough,calc_version,calc_time FROM db_amazon.product_inventory_health WHERE (health_status = ''NEEDS_DATA'' OR data_enough = 0) AND sku NOT LIKE ''amzn.gr.%'' AND (asin IS NULL OR asin NOT LIKE ''amzn.gr.%'')',
    updated_at = NOW()
WHERE rule_code = 'INVENTORY_HEALTH_NEEDS_DATA';

-- 4) 清除这两类规则下 amzn.gr 的 OPEN 问题（备份已在步骤1）
DELETE FROM db_amazon.t_dq_issue
WHERE rule_code IN ('PRODUCT_OPEN_DATE_MISSING','INVENTORY_HEALTH_NEEDS_DATA')
  AND issue_status = 'OPEN'
  AND (LOWER(object_id) LIKE 'amzn.gr.%' OR LOWER(asin) LIKE 'amzn.gr.%');

-- 5) 校验输出
SELECT 'R7_sql_excl_amzngr' AS item,
       (SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='PRODUCT_OPEN_DATE_MISSING' AND check_sql LIKE '%EXCL_AMZNGR_20261216%') AS ok;
SELECT 'R5_sql_excl_amzngr' AS item,
       (SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='INVENTORY_HEALTH_NEEDS_DATA' AND check_sql LIKE '%EXCL_AMZNGR_20261216%') AS ok;
SELECT 'issue_backup_rows' AS item, (SELECT COUNT(*) FROM db_amazon.t_dq_issue_amzngr_bak_20261216) AS cnt;
SELECT 'remaining_open_amzngr_r7r5' AS item, COUNT(*) AS cnt
FROM db_amazon.t_dq_issue
WHERE rule_code IN ('PRODUCT_OPEN_DATE_MISSING','INVENTORY_HEALTH_NEEDS_DATA') AND issue_status = 'OPEN'
  AND (LOWER(object_id) LIKE 'amzn.gr.%' OR LOWER(asin) LIKE 'amzn.gr.%');

SELECT '=== DHC exclude-amzngr R7/R5 applied ===' AS result;
