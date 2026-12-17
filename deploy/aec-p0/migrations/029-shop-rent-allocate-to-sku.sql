-- =============================================================================
-- 迁移 029：店铺级月租费用按销售额权重分摊到 SKU（销售利润"店铺级费用"口径落地）
-- 目标库：db_amazon
--
-- 业务口径（用户 2026-12-17 明确）：
--   1) 广告费、仓储费精确到 ASIN 级，不参与分摊 —— 页面已走 rpt_* 报告口径（ASIN 级），
--      本迁移完全不触碰 share_adv_spend_fee / share_storage_fee / share_long_storage_fee 等字段。
--   2) 只分摊"店铺级别、无法归到 ASIN"的费用：Subscription Fee（店铺月租）+ Payable to Amazon
--      （店铺级杂项），落到 share_shop_other_fee，供 SalesProfitBridge 的 shopOtherFee 消费。
--
-- 分摊算法（严格按账单归属月，不跨期臆造）：
--   对每个月租费用行（t_amz_settlement_report，sku 为空），取其 amazonAuthId + marketplace_name
--   + 结算月(DATE_FORMAT '%Y-%m')；在同店铺同站点同月的结算宽表 SKU 行中，按 |principal| 占比分摊：
--       alloc = rent_month_total × |sku.principal| / SUM(|principal|) over(店铺,站点,月)
--   只回填到"费用实际所属月"的宽表行；某月无店铺月租账单则该月行保持 NULL（NEEDS_DATA，
--   待账单到账后重跑本脚本即可，脚本幂等）。绝不把旧月租金摊到新月。
--
-- 纪律：幂等（仅填空 NULL/0）、只 UPDATE share_shop_other_fee 一个字段、
--       分摊合计在店铺/站点/月粒度精确闭合到账单总额、可回滚。
-- 执行：docker exec wm-p0-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" --default-character-set=utf8mb4 < 本文件
-- 验证：029-shop-rent-allocate-to-sku-verify.sql（只读 DRY-RUN）
-- 回滚：rollback-029-shop-rent-allocate-to-sku.sql
-- =============================================================================
SET NAMES utf8mb4;

UPDATE db_amazon.t_amz_settlement_summary_sku_month s
JOIN (
    SELECT w.amazonAuthId, w.marketplace_name, w.ym, w.sku,
           ROUND(w.principal / w.base * r.rent, 8) AS alloc
    FROM (
        SELECT amazonAuthId, marketplace_name, sku,
               DATE_FORMAT(posted_date, '%Y-%m') AS ym,
               ABS(principal) AS principal,
               SUM(ABS(principal)) OVER (
                   PARTITION BY amazonAuthId, marketplace_name, DATE_FORMAT(posted_date, '%Y-%m')
               ) AS base
        FROM db_amazon.t_amz_settlement_summary_sku_month
        WHERE principal > 0 AND sku NOT LIKE '*'
    ) w
    JOIN (
        SELECT amazonAuthId, marketplace_name,
               DATE_FORMAT(posted_date, '%Y-%m') AS ym,
               SUM(amount) AS rent
        FROM db_amazon.t_amz_settlement_report
        WHERE (sku IS NULL OR sku = '')
          AND amount_description IN ('Subscription Fee', 'Payable to Amazon')
          AND amount <> 0
        GROUP BY amazonAuthId, marketplace_name, DATE_FORMAT(posted_date, '%Y-%m')
    ) r
      ON  r.amazonAuthId     = w.amazonAuthId
      AND r.marketplace_name = w.marketplace_name
      AND r.ym               = w.ym
    WHERE w.base > 0
) a
  ON  a.amazonAuthId     = s.amazonAuthId
  AND a.marketplace_name = s.marketplace_name
  AND a.ym               = DATE_FORMAT(s.posted_date, '%Y-%m')
  AND a.sku              = s.sku
SET s.share_shop_other_fee = a.alloc
WHERE (s.share_shop_other_fee IS NULL OR s.share_shop_other_fee = 0)
  AND a.alloc <> 0;
