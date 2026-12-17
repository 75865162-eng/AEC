-- 回滚 030：删除"历史同窗口置信度"4列（不改动既有业务数据）
SET NAMES utf8mb4;

ALTER TABLE db_amazon.product_demand_forecasts DROP COLUMN IF EXISTS hist_complete;
ALTER TABLE db_amazon.product_demand_forecasts DROP COLUMN IF EXISTS hist_data_status;
ALTER TABLE db_amazon.product_demand_forecasts DROP COLUMN IF EXISTS hist_month_qty;
ALTER TABLE db_amazon.product_demand_forecasts DROP COLUMN IF EXISTS hist_ref_months;

SELECT '030 rolled back' AS status;
