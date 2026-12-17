-- ============================================================================
-- 026 成本链路补齐 · 只读验证脚本（DRY-RUN，绝不含写操作）
-- 用途：回填前确认「源头 v2 物料参考价有数 + 可关联 + 影响行数」，回填后复核覆盖率。
-- 用法：docker exec -i wm-p0-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" --default-character-set=utf8mb4 < 本文件
-- 判定：C1.purchase_cost_rows=369 且 C3.cover_rows=209 且 C3.dup_keys=0 → 可执行回填。
-- ============================================================================
SET NAMES utf8mb4;

-- C1 源头：v2 采购成本覆盖（预期 369/369，成本版本=物料参考价估算）
SELECT 'C1_v2采购成本覆盖' AS chk,
       COUNT(*) AS total_rows,
       SUM(purchase_cost IS NOT NULL AND purchase_cost<>0) AS purchase_cost_rows,
       SUM(inbound_cost IS NOT NULL AND inbound_cost<>0) AS inbound_cost_rows,
       COUNT(DISTINCT sku) AS sku_count,
       COUNT(DISTINCT marketplace) AS market_count
FROM db_amazon.t_profit_result_v2;

-- C2 回填前基线：宽表 local_price / local_fifo_cost 覆盖
SELECT 'C2_回填前宽表成本覆盖' AS chk,
       COUNT(*) AS settle_rows,
       SUM(local_price IS NOT NULL AND local_price<>0) AS has_material_price,
       SUM(local_fifo_cost IS NOT NULL AND local_fifo_cost<>0) AS has_fifo_cost,
       SUM(local_fifo_shipment_fee IS NOT NULL AND local_fifo_shipment_fee<>0) AS has_fifo_transfee
FROM db_amazon.t_amz_settlement_summary_sku_month;

-- C3 可回填匹配：缺价行能关联到 v2 的行数 + 关联键唯一性 + 金额合理性
SELECT 'C3_可回填匹配' AS chk,
       COUNT(*) AS cover_rows,
       SUM(v.purchase_cost < 0) AS negative_cost_rows,
       ROUND(MIN(v.purchase_cost),4) AS min_cost,
       ROUND(MAX(v.purchase_cost),4) AS max_cost,
       ROUND(SUM(v.purchase_cost),2) AS sum_cost
FROM db_amazon.t_amz_settlement_summary_sku_month s
JOIN db_amazon.t_profit_result_v2 v
  ON v.sku = s.sku
 AND v.period = s.posted_date
 AND v.marketplace = s.marketplace_name
WHERE (s.local_price IS NULL OR s.local_price = 0)
  AND v.purchase_cost IS NOT NULL AND v.purchase_cost <> 0;

SELECT 'C3b_关联键唯一性' AS chk,
       COUNT(*) AS dup_keys
FROM (
    SELECT sku, period, marketplace, COUNT(*) c
    FROM db_amazon.t_profit_result_v2
    GROUP BY sku, period, marketplace
    HAVING c > 1
) t;

-- C4 真实批次源表覆盖（预期全 0 → 证明不能用 FIFO，只能走物料价）
SELECT 'C4_真实批次源表' AS chk,
       (SELECT COUNT(*) FROM db_amazon.t_erp_ship_inbounditem) AS inbounditem_rows,
       (SELECT COUNT(*) FROM db_amazon.t_erp_ship_v2_inboundshipment_item) AS v2_inbounditem_rows,
       (SELECT COUNT(*) FROM db_amazon.t_profit_cost_history) AS cost_history_rows;

-- C5 回填后复核（回填后执行）：预期 has_material_price = settle_rows = 369
SELECT 'C5_回填后复核' AS chk,
       COUNT(*) AS settle_rows,
       SUM(local_price IS NOT NULL AND local_price<>0) AS has_material_price,
       ROUND(100.0*SUM(local_price IS NOT NULL AND local_price<>0)/COUNT(*),2) AS coverage_pct
FROM db_amazon.t_amz_settlement_summary_sku_month;
