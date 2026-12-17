-- =============================================================================
-- 迁移 025：本地产品新增「海运运费单价」字段，用于头程物流费用按重量兜底计算
-- 背景：统一利润引擎 inboundCost 原写死 null（注释"源表无独立头程字段"），
--       而月表 local_shipment_item_fee 生产全为 0，导致所有 SKU 毛利 NEEDS_DATA。
-- 方案：真实货件头程优先；为空时按 本地产品计费重(max(实重,体积重)) × 海运运费单价 兜底。
--       本迁移新增单价字段，默认 12 元/kg（用户 2026-12-17 确认）。
-- 执行：mysql -uroot -p < 本文件（通过 docker exec -i wm-p0-mysql mysql ...）。
--       首次执行前确认列不存在：SELECT COUNT(*) FROM information_schema.COLUMNS
--       WHERE TABLE_SCHEMA='db_erp' AND TABLE_NAME='t_erp_material' AND COLUMN_NAME='sea_freight'; 应为 0。
-- 回滚：rollback-025-material-sea-freight.sql
-- =============================================================================

-- 1) 新增列（MySQL 8.0 无 ADD COLUMN IF NOT EXISTS，执行前人工确认列不存在）
ALTER TABLE `db_erp`.`t_erp_material`
  ADD COLUMN `sea_freight` DECIMAL(20,8) DEFAULT 12.00000000
  COMMENT '海运运费单价(元/kg),头程按重量兜底用' AFTER `price_ship_wavg`;

-- 2) 存量数据按默认 12 元/kg 填充
UPDATE `db_erp`.`t_erp_material` SET `sea_freight` = 12.00000000 WHERE `sea_freight` IS NULL;

-- 3) 校验输出
SELECT COUNT(*) AS total_material,
       SUM(sea_freight IS NOT NULL) AS with_sea_freight
FROM `db_erp`.`t_erp_material`;
