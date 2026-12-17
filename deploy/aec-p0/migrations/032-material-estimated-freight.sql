-- =============================================================================
-- 迁移 032：本地产品新增「预估头程运费」存储字段
-- 背景：详情页「预估头程运费」原为前端按 计费重(max 实重,体积重) × 海运单价 实时计算，
--       无法随「导入产品」批量维护。用户裁决(2026-12-17)：新增独立存储字段，
--       由 Excel 导入写入并落库，详情页改为读取该存储值（无值时回退实时计算），
--       使「海运单价」「预估头程运费」两个新字段与其余字段一样可导出、可导入。
-- 方案：新增 estimated_freight 列(元/个)，默认 NULL（NULL=未维护，前端回退实时算）。
--       与 025 的 sea_freight(海运单价 元/kg) 同为 db_erp.t_erp_material 字段。
-- 执行：mysql -uroot -p < 本文件（通过 docker exec -i wm-p0-mysql mysql ...）。
--       MySQL 8.0 无 ADD COLUMN IF NOT EXISTS，脚本内用 information_schema 判定后动态执行，幂等。
-- 回滚：rollback-032-material-estimated-freight.sql
-- =============================================================================

SET @col_exists = (
  SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_erp' AND TABLE_NAME='t_erp_material' AND COLUMN_NAME='estimated_freight'
);
SET @ddl = IF(@col_exists = 0,
  'ALTER TABLE `db_erp`.`t_erp_material` ADD COLUMN `estimated_freight` DECIMAL(20,8) DEFAULT NULL COMMENT ''预估头程运费(元/个),可由导入维护并存储,详情页展示'' AFTER `sea_freight`',
  'SELECT ''estimated_freight already exists, skip'' AS msg'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 校验输出
SELECT COUNT(*) AS total_material,
       SUM(estimated_freight IS NOT NULL) AS with_estimated_freight
FROM `db_erp`.`t_erp_material`;
