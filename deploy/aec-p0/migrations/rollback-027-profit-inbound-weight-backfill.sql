-- =============================================================================
-- 回滚 027：清空由头程重量兜底回填的 local_shipment_item_fee
-- 精确集合：能关联到本地产品尺寸重量且 sea_freight>0 的结算行（即本次回填作用行）。
-- 注意：若回填后人工维护过这些行头程，执行前请用 verify 留档。
-- 目标库：db_amazon
-- =============================================================================
SET NAMES utf8mb4;

UPDATE db_amazon.t_amz_settlement_summary_sku_month s
JOIN (
    SELECT p.sku AS k FROM db_amazon.t_product_info p
    JOIN db_erp.t_erp_material m ON m.sku=p.asin AND m.isDelete=0
    JOIN db_erp.t_dimensions d ON d.id=m.pkgDimensions
    WHERE p.asin<>'Non-ASIN' AND d.weight>0 AND d.length>0 AND d.width>0 AND d.height>0 AND m.sea_freight>0
    GROUP BY p.sku
) fb ON fb.k = s.sku
SET s.local_shipment_item_fee = NULL
WHERE s.local_shipment_item_fee IS NOT NULL AND s.local_shipment_item_fee <> 0;
