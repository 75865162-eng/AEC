-- =============================================================================
-- 027 头程重量兜底回填 · 只读验证（DRY-RUN，零写操作）
-- 判定：V3 可回填行数 > 0 且 V4 聚合键唯一(每组1行) → 可执行回填。
-- =============================================================================
SET NAMES utf8mb4;

-- V1 本地产品头程可算 SKU 数（预期 10，单价 0.48~11.29）
SELECT 'V1_本地头程可算' AS chk, COUNT(*) AS skus,
       ROUND(MIN(inbound),4) mn, ROUND(MAX(inbound),4) mx
FROM (
  SELECT m.sku k, GREATEST(d.weight, ROUND(d.length*d.width*d.height/5000,4))*m.sea_freight inbound
  FROM db_erp.t_erp_material m JOIN db_erp.t_dimensions d ON d.id=m.pkgDimensions
  WHERE m.isDelete=0 AND d.weight>0 AND d.length>0 AND d.width>0 AND d.height>0 AND m.sea_freight>0
) x;

-- V2 结算宽表头程字段回填前覆盖（预期全 0）
SELECT 'V2_回填前头程覆盖' AS chk, COUNT(*) AS settle_rows,
       SUM(local_shipment_item_fee IS NOT NULL AND local_shipment_item_fee<>0) AS has_ship_fee,
       SUM(local_fifo_shipment_fee IS NOT NULL AND local_fifo_shipment_fee<>0) AS has_fifo_fee
FROM db_amazon.t_amz_settlement_summary_sku_month;

-- V3 可回填的结算行明细（dry-run 预览：应 2 个 SKU，每行金额一致）
SELECT s.sku, s.posted_date, s.marketplace_name, fb.unit_inbound
FROM db_amazon.t_amz_settlement_summary_sku_month s
JOIN (
    SELECT k AS sku, MIN(inbound) AS unit_inbound FROM (
        SELECT p.sku AS k, GREATEST(d.weight, ROUND(d.length*d.width*d.height/5000,4))*m.sea_freight AS inbound
        FROM db_amazon.t_product_info p
        JOIN db_erp.t_erp_material m ON m.sku=p.asin AND m.isDelete=0
        JOIN db_erp.t_dimensions d ON d.id=m.pkgDimensions
        WHERE p.asin<>'Non-ASIN' AND d.weight>0 AND d.length>0 AND d.width>0 AND d.height>0 AND m.sea_freight>0
        UNION ALL
        SELECT m.sku AS k, GREATEST(d.weight, ROUND(d.length*d.width*d.height/5000,4))*m.sea_freight
        FROM db_erp.t_erp_material m JOIN db_erp.t_dimensions d ON d.id=m.pkgDimensions
        WHERE m.sku LIKE 'B0%' AND m.isDelete=0 AND d.weight>0 AND d.length>0 AND d.width>0 AND d.height>0 AND m.sea_freight>0
        UNION ALL
        SELECT pi.fnsku AS k, GREATEST(d.weight, ROUND(d.length*d.width*d.height/5000,4))*m.sea_freight
        FROM db_amazon.t_product_info pi
        JOIN db_erp.t_erp_material m ON m.sku=pi.asin AND m.isDelete=0
        JOIN db_erp.t_dimensions d ON d.id=m.pkgDimensions
        WHERE pi.fnsku<>'' AND pi.asin<>'Non-ASIN' AND d.weight>0 AND d.length>0 AND d.width>0 AND d.height>0 AND m.sea_freight>0
    ) x GROUP BY k
) fb ON fb.sku = s.sku
WHERE (s.local_shipment_item_fee IS NULL OR s.local_shipment_item_fee=0);

-- V4 回填后复核（执行 027 后）：应 2 个 SKU 的头程字段 > 0
SELECT 'V4_回填后复核' AS chk,
       COUNT(*) AS rows_with_inbound,
       COUNT(DISTINCT sku) AS skus,
       ROUND(MIN(local_shipment_item_fee),4) mn,
       ROUND(MAX(local_shipment_item_fee),4) mx
FROM db_amazon.t_amz_settlement_summary_sku_month
WHERE local_shipment_item_fee IS NOT NULL AND local_shipment_item_fee <> 0;
