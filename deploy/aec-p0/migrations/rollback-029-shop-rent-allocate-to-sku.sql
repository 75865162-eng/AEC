-- =============================================================================
-- 回滚 029：清空本次分摊写入的 share_shop_other_fee
-- 注意：029 只填空（原值 NULL/0），故回滚统一置回 NULL 即可恢复原状。
--       若该字段此前存在人工值会被 029 跳过（只填空），本回滚不影响非本次写入的行——
--       为精确起见，按"有店铺月租账单的店铺/站点/月"范围清空。
-- 执行：docker exec wm-p0-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" < 本文件
-- =============================================================================
SET NAMES utf8mb4;

UPDATE db_amazon.t_amz_settlement_summary_sku_month s
JOIN (
    SELECT DISTINCT amazonAuthId, marketplace_name, DATE_FORMAT(posted_date,'%Y-%m') AS ym
    FROM db_amazon.t_amz_settlement_report
    WHERE (sku IS NULL OR sku='')
      AND amount_description IN ('Subscription Fee','Payable to Amazon') AND amount<>0
) b
  ON  b.amazonAuthId=s.amazonAuthId
  AND b.marketplace_name=s.marketplace_name
  AND b.ym=DATE_FORMAT(s.posted_date,'%Y-%m')
SET s.share_shop_other_fee = NULL
WHERE s.share_shop_other_fee <> 0;
