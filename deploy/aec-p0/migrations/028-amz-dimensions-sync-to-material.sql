-- ============================================================================
-- 028 亚马逊尺寸重量同步到本地产品（主脚本，幂等）
-- ============================================================================
-- 【背景】用户要求：把亚马逊产品尺寸重量同步到本地产品；海运运费兜底基于
--         亚马逊官方尺寸 + 配置海运单价，是"接近真实值"，不是估算。
-- 【数据源】db_amazon.t_amz_dimensions（亚马逊 Catalog API 拉回，inches/pounds）
--          <- t_product_info.pageDimensions <- t_product_info.asin = t_erp_material.sku
-- 【目标】db_erp.t_dimensions（cm/kg） + t_erp_material.pkgDimensions
-- 【转换口径】复用 MaterialServiceImpl.copyDimsForProduct 权威实现：
--          L/W/H inches ×2.54 -> cm; weight pounds ×0.453 -> kg; scale=2 DOWN; 单位置 NULL
-- 【幂等/安全】
--   1) 只处理 pkgDimensions IS NULL OR =0 的产品，绝不覆盖已有人工/已同步值（11条）
--   2) 一个 SKU 多站点尺寸值一致(已验证)，取 MIN(d.id) 代表行，一对一
--   3) 用映射临时表保证 INSERT 与 UPDATE 精确关联
--   4) 雪花ID用 当前时间戳(ms)*10000 + 序号 生成，与现有613条(2.13e18量级)不冲突
-- 【可回滚】见 rollback-028-amz-dimensions-sync-to-material.sql
-- ============================================================================
SET NAMES utf8mb4;

-- ---------- 0. 清理可能残留的临时表 / 建立回滚日志表（幂等重入） ----------
DROP TEMPORARY TABLE IF EXISTS db_erp.tmp_dim_map;
CREATE TABLE IF NOT EXISTS db_erp.t_dim_sync_028_log (
    material_id BIGINT UNSIGNED NOT NULL,
    sku VARCHAR(50) DEFAULT NULL,
    new_dim_id BIGINT UNSIGNED NOT NULL,
    sync_time DATETIME DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (material_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- ---------- 1. 建立映射表：material_id -> 新dim_id + 转换后尺寸 ----------
-- ROW_NUMBER 生成稳定序号；MIN(pageDimensions) 保证一个 material 一行
CREATE TEMPORARY TABLE db_erp.tmp_dim_map AS
SELECT
    x.material_id,
    x.sku,
    CAST(
        (UNIX_TIMESTAMP(NOW(3)) * 1000)  -- 毫秒级时间戳
        AS UNSIGNED
    ) * 100000 + x.rn AS new_dim_id,
    x.l_cm, x.w_cm, x.h_cm, x.wt_kg
FROM (
    SELECT
        m.id AS material_id,
        m.sku,
        ROW_NUMBER() OVER (ORDER BY m.id) AS rn,
        ROUND(MIN(d.length) * 2.54, 2)  AS l_cm,
        ROUND(MIN(d.width)  * 2.54, 2)  AS w_cm,
        ROUND(MIN(d.height) * 2.54, 2)  AS h_cm,
        ROUND(MIN(d.weight) * 0.453, 2) AS wt_kg
    FROM db_erp.t_erp_material m
    JOIN db_amazon.t_product_info p
      ON p.asin = m.sku AND p.asin <> 'Non-ASIN'
     AND p.pageDimensions IS NOT NULL AND p.pageDimensions > 0
    JOIN db_amazon.t_amz_dimensions d ON d.id = p.pageDimensions
    WHERE m.isDelete = 0
      AND (m.pkgDimensions IS NULL OR m.pkgDimensions = 0)
      AND d.length > 0 AND d.width > 0 AND d.height > 0 AND d.weight > 0
    GROUP BY m.id, m.sku
) x;

-- ---------- 2. 写入回滚日志（持久表，供精确回滚） ----------
-- 只记录本次真正要同步的行；重入时因 pkg 已填，db_erp.tmp_dim_map 为空，日志不重复
INSERT IGNORE INTO db_erp.t_dim_sync_028_log (material_id, sku, new_dim_id)
SELECT material_id, sku, new_dim_id FROM db_erp.tmp_dim_map;

-- ---------- 3. 写入本地尺寸表（cm/kg，单位字段 NULL） ----------
-- 用日志表为准，避免本次生成ID与日志ID不一致
INSERT INTO db_erp.t_dimensions
    (id, length, length_units, width, width_units, height, height_units, weight, weight_units)
SELECT
    g.new_dim_id, t.l_cm, NULL, t.w_cm, NULL, t.h_cm, NULL, t.wt_kg, NULL
FROM db_erp.t_dim_sync_028_log g
JOIN db_erp.tmp_dim_map t ON t.material_id = g.material_id
WHERE NOT EXISTS (SELECT 1 FROM db_erp.t_dimensions d WHERE d.id = g.new_dim_id);

-- ---------- 4. 回填物料主档 pkgDimensions ----------
UPDATE db_erp.t_erp_material m
JOIN db_erp.t_dim_sync_028_log g ON g.material_id = m.id
JOIN db_erp.tmp_dim_map t ON t.material_id = m.id
SET m.pkgDimensions = g.new_dim_id
WHERE (m.pkgDimensions IS NULL OR m.pkgDimensions = 0);

-- ---------- 4. 结果核对 ----------
SELECT '028_本次同步产品数' AS chk, COUNT(*) AS n FROM db_erp.tmp_dim_map;
SELECT '028_同步后本地产品pkg覆盖' AS chk,
       COUNT(*) AS total,
       SUM(pkgDimensions IS NOT NULL AND pkgDimensions > 0) AS has_pkg,
       ROUND(100.0*SUM(pkgDimensions IS NOT NULL AND pkgDimensions > 0)/COUNT(*),2) AS pct
FROM db_erp.t_erp_material WHERE isDelete = 0;
SELECT '028_同步后样例' AS chk, m.sku, d.length, d.width, d.height, d.weight
FROM db_erp.t_erp_material m JOIN db_erp.t_dimensions d ON d.id = m.pkgDimensions
WHERE m.sku IN ('B0FB352GPS','B0F3XHBYCY','B0FB37V8G7');

DROP TEMPORARY TABLE IF EXISTS db_erp.tmp_dim_map;
