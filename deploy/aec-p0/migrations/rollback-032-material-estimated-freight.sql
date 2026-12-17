-- 回滚迁移 032：删除本地产品预估头程运费存储字段
SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_erp' AND TABLE_NAME='t_erp_material' AND COLUMN_NAME='estimated_freight'
);
SET @ddl = IF(@col_exists > 0,
  'ALTER TABLE `db_erp`.`t_erp_material` DROP COLUMN `estimated_freight`',
  'SELECT ''estimated_freight not exists, skip'' AS msg'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
