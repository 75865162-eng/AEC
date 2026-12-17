-- =============================================================================
-- 029 店铺月租分摊 · 只读验证（DRY-RUN，零写操作）
-- 判定：V2 每个月/站点分摊合计精确闭合到店铺月租账单；V3 页面取数月可见行数 > 0。
-- =============================================================================
SET NAMES utf8mb4;

-- V1 店铺月租账单（源，按店铺+站点+月）
SELECT 'V1_店铺月租账单' AS chk, DATE_FORMAT(posted_date,'%Y-%m') AS ym,
       marketplace_name, ROUND(SUM(amount),2) AS rent
FROM db_amazon.t_amz_settlement_report
WHERE (sku IS NULL OR sku='')
  AND amount_description IN ('Subscription Fee','Payable to Amazon') AND amount<>0
GROUP BY DATE_FORMAT(posted_date,'%Y-%m'), marketplace_name
ORDER BY ym DESC, marketplace_name;

-- V2 分摊 DRY-RUN：每店铺/站点/月的分摊合计应 == 账单租金（闭合校验）
SELECT t.ym, t.marketplace_name,
       ROUND(SUM(t.alloc),2) AS allocated, ROUND(MAX(t.rent),2) AS bill_rent,
       COUNT(*) AS sku_rows
FROM (
    SELECT w.amazonAuthId, w.marketplace_name, w.ym, w.sku,
           ROUND(w.principal/w.base * r.rent, 8) AS alloc, r.rent
    FROM (
        SELECT amazonAuthId, marketplace_name, sku,
               DATE_FORMAT(posted_date,'%Y-%m') AS ym, ABS(principal) AS principal,
               SUM(ABS(principal)) OVER (PARTITION BY amazonAuthId, marketplace_name, DATE_FORMAT(posted_date,'%Y-%m')) AS base
        FROM db_amazon.t_amz_settlement_summary_sku_month
        WHERE principal>0 AND sku NOT LIKE '*'
    ) w
    JOIN (
        SELECT amazonAuthId, marketplace_name, DATE_FORMAT(posted_date,'%Y-%m') AS ym, SUM(amount) AS rent
        FROM db_amazon.t_amz_settlement_report
        WHERE (sku IS NULL OR sku='') AND amount_description IN ('Subscription Fee','Payable to Amazon') AND amount<>0
        GROUP BY amazonAuthId, marketplace_name, DATE_FORMAT(posted_date,'%Y-%m')
    ) r ON r.amazonAuthId=w.amazonAuthId AND r.marketplace_name=w.marketplace_name AND r.ym=w.ym
    WHERE w.base>0
) t GROUP BY t.ym, t.marketplace_name ORDER BY t.ym DESC, t.marketplace_name;

-- V3 回填前覆盖（预期全 0）
SELECT 'V3_回填前覆盖' AS chk, COUNT(*) total,
       SUM(share_shop_other_fee IS NOT NULL AND share_shop_other_fee<>0) AS has_share
FROM db_amazon.t_amz_settlement_summary_sku_month;

-- V4 回填后复核（执行 029 后）：分摊行 > 0
SELECT 'V4_回填后复核' AS chk, COUNT(*) rows_with_share,
       COUNT(DISTINCT sku) skus, DATE_FORMAT(MIN(posted_date),'%Y-%m') min_ym,
       DATE_FORMAT(MAX(posted_date),'%Y-%m') max_ym
FROM db_amazon.t_amz_settlement_summary_sku_month
WHERE share_shop_other_fee IS NOT NULL AND share_shop_other_fee<>0;
