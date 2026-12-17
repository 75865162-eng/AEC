-- ============================================================================
-- 回滚 026 成本链路补齐（物料价回流版）
-- 作用：把本次由 v2 物料参考价回填的 local_price 清回 NULL。
-- 精确集合：仅清空「sku+period+marketplace 能关联到 v2 且 current local_price 非空」的结算行，
--           即本次回填作用的那 209 行（回填前均为 NULL/0）。
-- 注意：若回填后有人为手工维护过这些行的 local_price，执行前请先用 verify 留档。
-- 目标库：db_amazon
-- ============================================================================
SET NAMES utf8mb4;

UPDATE db_amazon.t_amz_settlement_summary_sku_month s
JOIN db_amazon.t_profit_result_v2 v
  ON v.sku = s.sku
 AND v.period = s.posted_date
 AND v.marketplace = s.marketplace_name
SET s.local_price = NULL
WHERE s.local_price IS NOT NULL
  AND s.local_price <> 0
  AND v.purchase_cost IS NOT NULL
  AND v.purchase_cost <> 0;
