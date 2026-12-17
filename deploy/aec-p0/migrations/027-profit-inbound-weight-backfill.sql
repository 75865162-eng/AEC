-- =============================================================================
-- 迁移 027：销售利润页面头程运费——本地产品计费重兜底回填结算宽表
-- 目标库：db_amazon
-- 背景：页面 analysis/wideList 走 SalesProfitBridge 路径，头程仅从结算宽表
--       local_shipment_item_fee / local_fifo_shipment_fee 取数（生产全 0），
--       未接入远端 7e12c3a6 在利润中心V2实现的「计费重×海运运费单价」兜底。
-- 口径（与 ProfitV2ServiceImpl.loadLocalInboundCost 完全一致）：
--       单位头程 = GREATEST(实重kg, 长×宽×高cm/5000) × sea_freight(元/kg)
--       尺寸取包装尺寸 pkgdimensions（货代按外箱计费口径）；单价取 t_erp_material.sea_freight（默认12）
--       三条关联链路：seller-sku→t_product_info.asin→material；ASIN型sku；FNSKU→asin
--       仅当尺寸重量/单价齐全才算；缺失不臆造、保持 NULL（NEEDS_DATA）
-- 本次动作：把算出的单位头程回填到结算宽表 local_shipment_item_fee（单价口径，与采购成本local_price对称）
-- 纪律：幂等（仅填空/NULL）、只 UPDATE 头程一个字段、关联用 MIN() 聚合防一对多、可回滚。
--       来源标注为「重量兜底估算」由 Bridge 侧微调实现（见代码改动）。
-- 执行：docker exec -i wm-p0-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < 本文件
-- 验证：027-profit-inbound-weight-backfill-verify.sql（只读 DRY-RUN）
-- 回滚：rollback-027-profit-inbound-weight-backfill.sql
-- =============================================================================
SET NAMES utf8mb4;

UPDATE db_amazon.t_amz_settlement_summary_sku_month s
JOIN (
    -- 按结算行的 sku 聚合取 MIN，防止一个 sku 命中多条 material/dimension 造成一对多放大
    SELECT k AS sku, MIN(inbound) AS unit_inbound
    FROM (
        -- 链路1：seller sku → t_product_info.asin → t_erp_material → t_dimensions(pkg)
        SELECT p.sku AS k,
               GREATEST(d.weight, ROUND(d.length*d.width*d.height/5000,4)) * m.sea_freight AS inbound
        FROM db_amazon.t_product_info p
        JOIN db_erp.t_erp_material m ON m.sku = p.asin AND m.isDelete = 0
        JOIN db_erp.t_dimensions d ON d.id = m.pkgDimensions
        WHERE p.asin IS NOT NULL AND p.asin <> '' AND p.asin <> 'Non-ASIN'
          AND d.weight > 0 AND d.length > 0 AND d.width > 0 AND d.height > 0 AND m.sea_freight > 0
        UNION ALL
        -- 链路2：ASIN 型 sku（sku 本身 B0 开头）
        SELECT m.sku AS k,
               GREATEST(d.weight, ROUND(d.length*d.width*d.height/5000,4)) * m.sea_freight AS inbound
        FROM db_erp.t_erp_material m
        JOIN db_erp.t_dimensions d ON d.id = m.pkgDimensions
        WHERE m.sku LIKE 'B0%' AND m.isDelete = 0
          AND d.weight > 0 AND d.length > 0 AND d.width > 0 AND d.height > 0 AND m.sea_freight > 0
        UNION ALL
        -- 链路3：FNSKU → t_product_info.asin → t_erp_material → t_dimensions(pkg)
        SELECT pi.fnsku AS k,
               GREATEST(d.weight, ROUND(d.length*d.width*d.height/5000,4)) * m.sea_freight AS inbound
        FROM db_amazon.t_product_info pi
        JOIN db_erp.t_erp_material m ON m.sku = pi.asin AND m.isDelete = 0
        JOIN db_erp.t_dimensions d ON d.id = m.pkgDimensions
        WHERE pi.fnsku IS NOT NULL AND pi.fnsku <> '' AND pi.asin <> 'Non-ASIN'
          AND d.weight > 0 AND d.length > 0 AND d.width > 0 AND d.height > 0 AND m.sea_freight > 0
    ) all_chain
    GROUP BY k
) fb
  ON fb.sku = s.sku
SET s.local_shipment_item_fee = ROUND(fb.unit_inbound, 8)
WHERE (s.local_shipment_item_fee IS NULL OR s.local_shipment_item_fee = 0)
  AND fb.unit_inbound > 0;
