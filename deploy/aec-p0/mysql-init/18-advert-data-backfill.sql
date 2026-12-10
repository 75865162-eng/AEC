-- 产品分析宽表-广告列补偿：把近7天广告聚合灌入 db_amazon.t_product_in_adv。
-- 背景：宽表(ProductInfoMapper.analysisWideWhere)按 t.id=adv.pid 取 t_product_in_adv 的广告列，
--       但该表由同步任务(updateAllOpt)填充；若任务未跑则为 0 行，导致广告列全空。
-- 口径：完全复用 ProductInOptMapper.xml updateAllOpt 的 7 天聚合口径
--       (db_amazon_adv.t_amz_advert_report_summary, bydate>-8d 且 <=-1d,
--        按 sellerid+marketplaceid+sku 聚合, join t_amazon_auth.sellerid + t_product_info)。
-- 幂等：pid 为主键，ON DUPLICATE KEY UPDATE 重复执行不产生重复行、结果一致。
-- 全限定库名：migrate.sh 对 db_admin 执行，此处显式跨库访问 db_amazon / db_amazon_adv。
-- 口径修正(2026-12-10)：adv_sales7 原误写广告订单数(orders7)，现改为真实广告销售额(totalsales7)；
--   无销售额数据时 sales/acos 均写 NULL(前端显示'-')，不造零。与 ProductInOptMapper.xml updateAllOpt/updateByAdvReport 保持一致。
SET NAMES utf8mb4;

INSERT INTO db_amazon.t_product_in_adv
  (pid, adv_impr7, adv_sales7, adv_clicks7, adv_spend7, adv_cpc7, adv_spc7, adv_ctr7, adv_acos7, lastupdate)
SELECT
  i.id,
  v.impressions7,
  CASE WHEN IFNULL(v.totalsales7,0)>0 THEN v.totalsales7 ELSE NULL END,
  v.clicks7, v.spend7, v.cpc7, v.spc7, v.ctr7,
  CASE WHEN IFNULL(v.totalsales7,0)=0 THEN NULL ELSE v.spend7/CASE WHEN IFNULL(v.totalsales7,1)=0 THEN 1 ELSE v.totalsales7 END END,
  NOW()
FROM db_amazon.t_product_info i
INNER JOIN db_amazon.t_amazon_auth a ON a.id=i.amazonauthid
INNER JOIN (
  SELECT sellerid, marketplaceid, sku,
    SUM(IFNULL(clicks,0)) clicks7,
    SUM(IFNULL(impressions,0)) impressions7,
    SUM(IFNULL(orders,0)) orders7,
    SUM(IFNULL(clicks,0))/CASE WHEN IFNULL(SUM(impressions),1)=0 THEN 1 ELSE SUM(impressions) END ctr7,
    SUM(IFNULL(orders,0))/CASE WHEN IFNULL(SUM(clicks),1)=0 THEN 1 ELSE SUM(clicks) END spc7,
    SUM(IFNULL(spend,0))/CASE WHEN IFNULL(SUM(clicks),1)=0 THEN 1 ELSE SUM(clicks) END cpc7,
    SUM(IFNULL(spend,0)) spend7,
    SUM(IFNULL(totalsales,0)) totalsales7
  FROM db_amazon_adv.t_amz_advert_report_summary
  WHERE bydate > DATE_ADD(CURDATE(), INTERVAL -8 DAY)
    AND bydate <= DATE_ADD(CURDATE(), INTERVAL -1 DAY)
  GROUP BY sellerid, marketplaceid, sku
) v ON v.sellerid=a.sellerid AND v.marketplaceid=i.marketplaceid AND v.sku=i.sku
ON DUPLICATE KEY UPDATE
  adv_impr7=VALUES(adv_impr7), adv_sales7=VALUES(adv_sales7), adv_clicks7=VALUES(adv_clicks7),
  adv_spend7=VALUES(adv_spend7), adv_cpc7=VALUES(adv_cpc7), adv_spc7=VALUES(adv_spc7),
  adv_ctr7=VALUES(adv_ctr7), adv_acos7=VALUES(adv_acos7), lastupdate=NOW();
