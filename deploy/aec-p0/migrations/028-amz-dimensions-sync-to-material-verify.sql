-- ============================================================================
-- 028 亚马逊尺寸重量同步到本地产品 —— 只读 DRY-RUN 验证脚本
-- 用途：在 apply 前确认源头数据、转换口径、待同步清单、幂等条件
-- 数据源：t_product_info.pageDimensions -> t_amz_dimensions（亚马逊官方包装尺寸，inches/pounds）
-- 目标：db_erp.t_dimensions（cm/kg）+ t_erp_material.pkgDimensions
-- 转换口径（复用 MaterialServiceImpl.copyDimsForProduct 权威实现）：
--   L/W/H: inches × 2.54 -> cm, scale=2 DOWN
--   weight: pounds × 0.453 -> kg, scale=2 DOWN
--   转换后单位字段置 NULL（与系统现有行为一致）
-- 幂等：仅处理 pkgDimensions IS NULL OR =0 且尚未同步的产品，不覆盖已有值
-- 本脚本零写操作
-- ============================================================================
SET NAMES utf8mb4;

-- V0 两张表规模
SELECT 'V0_表规模' AS chk,
       (SELECT COUNT(*) FROM db_amazon.t_amz_dimensions) AS amz_dim_rows,
       (SELECT COUNT(*) FROM db_erp.t_dimensions) AS erp_dim_rows,
       (SELECT COUNT(*) FROM db_erp.t_erp_material WHERE isDelete=0) AS material_rows;

-- V1 待同步产品数（pkg 空 + 有亚马逊包装尺寸）
SELECT 'V1_待同步产品数' AS chk, COUNT(DISTINCT m.id) AS n
FROM db_erp.t_erp_material m
JOIN db_amazon.t_product_info p
  ON p.asin = m.sku AND p.asin <> 'Non-ASIN' AND p.pageDimensions IS NOT NULL AND p.pageDimensions > 0
JOIN db_amazon.t_amz_dimensions d ON d.id = p.pageDimensions
WHERE m.isDelete = 0
  AND (m.pkgDimensions IS NULL OR m.pkgDimensions = 0)
  AND d.length > 0 AND d.width > 0 AND d.height > 0 AND d.weight > 0;

-- V2 单位分布（确认全部 inches/pounds，转换口径适用）
SELECT 'V2_单位分布' AS chk, d.length_units lu, d.weight_units wu, COUNT(*) c
FROM db_erp.t_erp_material m
JOIN db_amazon.t_product_info p
  ON p.asin = m.sku AND p.asin <> 'Non-ASIN' AND p.pageDimensions IS NOT NULL AND p.pageDimensions > 0
JOIN db_amazon.t_amz_dimensions d ON d.id = p.pageDimensions
WHERE m.isDelete = 0 AND (m.pkgDimensions IS NULL OR m.pkgDimensions = 0)
  AND d.length > 0 AND d.width > 0 AND d.height > 0 AND d.weight > 0
GROUP BY d.length_units, d.weight_units;

-- V3 转换样例（前12条：原值 -> cm/kg 换算值），验证 2.54 / 0.453 口径
SELECT 'V3_转换样例' AS chk, m.sku,
       d.length amz_l_in, d.width amz_w_in, d.height amz_h_in, d.weight amz_wt_lb,
       ROUND(d.length*2.54,2) l_cm, ROUND(d.width*2.54,2) w_cm,
       ROUND(d.height*2.54,2) h_cm, ROUND(d.weight*0.453,2) wt_kg
FROM db_erp.t_erp_material m
JOIN db_amazon.t_product_info p
  ON p.asin = m.sku AND p.asin <> 'Non-ASIN' AND p.pageDimensions IS NOT NULL AND p.pageDimensions > 0
JOIN db_amazon.t_amz_dimensions d ON d.id = p.pageDimensions
WHERE m.isDelete = 0 AND (m.pkgDimensions IS NULL OR m.pkgDimensions = 0)
  AND d.length > 0 AND d.width > 0 AND d.height > 0 AND d.weight > 0
LIMIT 12;

-- V4 一对多风险检查：一个 material 命中多个不同尺寸值（需聚合取1条）
SELECT 'V4_多站点多值SKU' AS chk, COUNT(*) AS dup_material
FROM (
  SELECT m.id
  FROM db_erp.t_erp_material m
  JOIN db_amazon.t_product_info p
    ON p.asin = m.sku AND p.asin <> 'Non-ASIN' AND p.pageDimensions IS NOT NULL AND p.pageDimensions > 0
  JOIN db_amazon.t_amz_dimensions d ON d.id = p.pageDimensions
  WHERE m.isDelete = 0 AND (m.pkgDimensions IS NULL OR m.pkgDimensions = 0)
    AND d.length > 0 AND d.width > 0 AND d.height > 0 AND d.weight > 0
  GROUP BY m.id
  HAVING COUNT(DISTINCT CONCAT(d.length,'|',d.width,'|',d.height,'|',d.weight)) > 1
) t;

-- V5 已同步产品（应有值，不参与本次）
SELECT 'V5_已有pkg产品数' AS chk, COUNT(*) AS n
FROM db_erp.t_erp_material
WHERE isDelete = 0 AND pkgDimensions IS NOT NULL AND pkgDimensions > 0;

-- V6 无可同步尺寸的本地产品（保持空，后续靠运营补录）
SELECT 'V6_仍无尺寸产品数' AS chk, COUNT(*) AS n
FROM db_erp.t_erp_material m
WHERE m.isDelete = 0 AND (m.pkgDimensions IS NULL OR m.pkgDimensions = 0)
  AND NOT EXISTS (
    SELECT 1 FROM db_amazon.t_product_info p
    JOIN db_amazon.t_amz_dimensions d ON d.id = p.pageDimensions
    WHERE p.asin = m.sku AND p.asin <> 'Non-ASIN' AND p.pageDimensions > 0
      AND d.length > 0 AND d.width > 0 AND d.height > 0 AND d.weight > 0
  );
