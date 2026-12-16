-- 已执行迁移 41 的内容不可变：远端新增的 ASIN 字段改由本增量脚本幂等补齐。
-- 兼容两种库状态：生产旧库无 asin 列；全新库由 01-init.sql 已建 asin 列。

SET @sql = (SELECT IF(
  (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_dq_issue' AND COLUMN_NAME='asin') = 0,
  'ALTER TABLE db_amazon.t_dq_issue ADD COLUMN `asin` VARCHAR(64) DEFAULT NULL COMMENT ''ASIN(商品域问题定位用; 源表无ASIN时保持NULL不臆造)'' AFTER `object_id`',
  'SELECT 1'
));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @sql = (SELECT IF(
  (SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_dq_issue' AND INDEX_NAME='idx_asin') = 0,
  'CREATE INDEX `idx_asin` ON db_amazon.t_dq_issue (`asin`)',
  'SELECT 1'
));
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 【2026-12-16 孤儿口径修正】历史残留商品（sku/asin/marketplaceid/amazonAuthId 全空、仅有 name）
-- 无任何 SKU/站点/账号锚点且商品名大量重复，无法从 API 按名唯一回填，属不可补录的历史孤儿数据，
-- 不应进入问题工作台。检测口径精确排除该类记录（有任一标识的可补录商品仍照常检出）。
-- 幂等标志串改为 EXCL_ORPHAN_20261216，确保旧版本库（无此标志）会被幂等更新。
UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT sku AS object_id, asin AS asin, marketplaceid AS marketplace FROM db_amazon.t_product_info WHERE (sku IS NULL OR sku = '''' OR asin IS NULL OR asin = '''' OR marketplaceid IS NULL OR marketplaceid = '''') AND NOT ((sku IS NULL OR sku = '''') AND (asin IS NULL OR asin = '''') AND (marketplaceid IS NULL OR marketplaceid = '''') AND (amazonAuthId IS NULL)) /* EXCL_ORPHAN_20261216 */',
    updated_at = NOW()
WHERE rule_code = 'PRODUCT_KEY_MISSING'
  AND (check_sql IS NULL OR check_sql NOT LIKE '%EXCL_ORPHAN_20261216%');
