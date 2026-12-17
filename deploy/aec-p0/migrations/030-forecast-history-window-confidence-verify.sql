-- 只读校验：030 历史同窗口置信度列是否落地、置信度分布
SET NAMES utf8mb4;

SELECT '列落地检查' AS chk,
  SUM(COLUMN_NAME='hist_ref_months')  AS hist_ref_months,
  SUM(COLUMN_NAME='hist_month_qty')   AS hist_month_qty,
  SUM(COLUMN_NAME='hist_data_status') AS hist_data_status,
  SUM(COLUMN_NAME='hist_complete')    AS hist_complete
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='product_demand_forecasts'
  AND COLUMN_NAME IN ('hist_ref_months','hist_month_qty','hist_data_status','hist_complete');

SELECT '置信度分布' AS chk, confidence, COUNT(*) AS cnt
FROM db_amazon.product_demand_forecasts
GROUP BY confidence ORDER BY cnt DESC;

SELECT '历史完整度分布' AS chk, hist_complete, hist_data_status, COUNT(*) AS cnt
FROM db_amazon.product_demand_forecasts
GROUP BY hist_complete, hist_data_status ORDER BY cnt DESC;

SELECT '公式版本' AS chk, formula_version, COUNT(*) AS cnt
FROM db_amazon.product_demand_forecasts
GROUP BY formula_version ORDER BY cnt DESC;
