-- 产品主档新增「已配对ASIN / 已配对标题」两列
-- 来源：本地SKU(=t_erp_material.sku) 通过 db_amazon.t_product_in_opt.msku 配对到亚马逊商品，
--       实时标题取 db_amazon.t_product_info.name。本脚本仅加存储列（供导入回写/兜底），
--       页面展示与导出优先实时 JOIN 取配对真值，未配对时回退到这两列。
-- 幂等：存在则跳过；本脚本经 db_admin/db_ai 连接执行，跨库用 db_erp. 全限定名。
SET NAMES utf8mb4;

SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_erp' AND TABLE_NAME='t_erp_material' AND COLUMN_NAME='paired_asin'
);
SET @sql = IF(@col_exists = 0,
  'ALTER TABLE db_erp.t_erp_material ADD COLUMN `paired_asin` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''已配对ASIN'' AFTER `name`',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_erp' AND TABLE_NAME='t_erp_material' AND COLUMN_NAME='paired_title'
);
SET @sql = IF(@col_exists = 0,
  'ALTER TABLE db_erp.t_erp_material ADD COLUMN `paired_title` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''已配对标题'' AFTER `paired_asin`',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
