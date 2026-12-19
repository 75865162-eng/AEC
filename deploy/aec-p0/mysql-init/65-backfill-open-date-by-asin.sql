-- 65-backfill-open-date-by-asin.sql
-- 目的：按同 ASIN 已落库的上架日期回填商品主档 t_product_info.openDate 缺失行。
-- 背景：上架日期来自 GET_MERCHANT_LISTINGS_ALL_DATA 的 open-date。当前 CA/MX/BR 站点未启用 API 授权
--       （t_amazonseller_market.disable=1，列表报表仅 US 站点请求），故这些站点主档 openDate 缺失；
--       US 主档也有少量历史同步行缺失。同 ASIN 在其他站点已通过历史同步落库 openDate，可作为可信依据回填。
-- 口径：仅填 openDate IS NULL 的行，绝不覆盖已有值；同 ASIN 取已有非空 openDate 的最早值（MIN），
--       避免把商品误判成新品；排除 amzn.gr.* 虚拟行（与 DQ 规则 PRODUCT_OPEN_DATE_MISSING 口径一致）。
--       幂等，可重复执行；SQL 全限定库名（迁移器可能对 db_admin / db_ai 各执行一次，实际只改 db_amazon）。
SET NAMES utf8mb4;

UPDATE db_amazon.t_product_info r
JOIN (
    SELECT asin, MIN(openDate) AS d
    FROM db_amazon.t_product_info
    WHERE openDate IS NOT NULL
      AND asin IS NOT NULL
      AND asin <> ''
      AND LOWER(sku) NOT LIKE 'amzn.gr.%'
    GROUP BY asin
) s ON s.asin = r.asin
SET r.openDate = s.d
WHERE r.openDate IS NULL
  AND r.asin IS NOT NULL
  AND r.asin <> ''
  AND LOWER(r.sku) NOT LIKE 'amzn.gr.%';
