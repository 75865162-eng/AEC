-- 产品主档新增「英文名」字段（基础信息-产品名称右侧）
-- 幂等：存在则跳过；本脚本经 db_admin/db_ai 连接执行，跨库用 db_erp. 全限定名。
SET NAMES utf8mb4;

SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_erp' AND TABLE_NAME='t_erp_material' AND COLUMN_NAME='english_name'
);
SET @sql = IF(@col_exists = 0,
  'ALTER TABLE db_erp.t_erp_material ADD COLUMN `english_name` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT ''产品英文名'' AFTER `name`',
  'SELECT 1'
);
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
