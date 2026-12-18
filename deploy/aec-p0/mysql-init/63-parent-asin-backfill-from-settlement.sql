-- 63-parent-asin-backfill-from-settlement.sql
-- 目的：复用现有结算月表 t_amz_settlement_summary_sku_month.parentasin 兜底商品主档父ASIN（仅填主档空值）。
-- 背景：全站父ASIN统一以 db_amazon.t_product_info.parentAsin 为准（商品列表、Listing分析、补货父SKU聚合
--       都复用该字段）。Catalog API(2022-04-01 relationships) 已全量回填一轮；另有少量 ASIN 只在结算报表
--       里带父ASIN而商品主档为空，此处按站点映射补写，避免再为这批单独调 API。
-- 约束：只填空值，绝不覆盖已有 parentAsin（Catalog API 结果优先）；幂等，可重复执行；SQL 全限定库名
--       （本脚本可能被迁移器对 db_admin / db_ai 各执行一次，实际只改 db_amazon）。
-- 说明：这批父ASIN多数不在商品主档，补货 parentMsku 会回退显示父ASIN作为聚合键；isparent 不改。
UPDATE db_amazon.t_product_info i
JOIN (
    SELECT asin,
           CASE marketplace_name
               WHEN 'Amazon.com' THEN 'ATVPDKIKX0DER'
               WHEN 'Amazon.ca' THEN 'A2EUQ1WTGCTBG2'
               WHEN 'Amazon.com.mx' THEN 'A1AM78C64UM0Y8'
           END AS marketplaceid,
           MAX(parentasin) AS parentasin
    FROM db_amazon.t_amz_settlement_summary_sku_month
    WHERE parentasin IS NOT NULL
      AND TRIM(parentasin) <> ''
      AND parentasin <> asin
      AND marketplace_name IN ('Amazon.com', 'Amazon.ca', 'Amazon.com.mx')
    GROUP BY asin, marketplace_name
) s ON s.asin = i.asin AND s.marketplaceid = i.marketplaceid
SET i.parentAsin = s.parentasin,
    i.parentMarketplace = s.marketplaceid
WHERE IFNULL(i.invalid, 0) = 0
  AND (i.parentAsin IS NULL OR TRIM(i.parentAsin) = '')
  AND s.marketplaceid IS NOT NULL;
