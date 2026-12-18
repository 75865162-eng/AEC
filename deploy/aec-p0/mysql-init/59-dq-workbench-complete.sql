-- DHC 首页问题工作台完善（2026-12-18）
-- 1) 利润缺口规则改为基于销售利润事实层（近30天有销量但缺采购成本/头程/结算），首页真实暴露问题
-- 2) 采购成本维修闭环：修复抽屉写本地物料主档 price，重算利润 V2 权威版本 + 重建事实层后自动闭环
-- 3) 广告规则改指真实广告事实表（原 AD_REPORT_DATA_MISSING 查不存在的表导致每次扫描失败；AD_REPORT_STALE 查空表形同虚设）
SET NAMES utf8mb4;

UPDATE db_amazon.t_dq_rule
SET rule_name = '采购成本缺失导致利润无法计算',
    rule_version = 'v2.0.0',
    check_sql = 'SELECT o.sku AS object_id, COALESCE(mp.point_name, o.marketplace_id) AS marketplace, MAX(o.asin) AS asin, CONCAT(''有销量 '', SUM(o.sale_num), '' 件但无采购成本'') AS current_value, ''采购成本(单位成本)'' AS expected_value, COUNT(DISTINCT o.stat_date) AS affected_count FROM db_amazon.fact_order_asin_day o LEFT JOIN db_amazon.t_marketplace mp ON mp.marketplaceId=o.marketplace_id WHERE o.stat_date >= DATE_SUB(CURDATE(), INTERVAL 30 DAY) AND o.sale_num > 0 AND o.sku IS NOT NULL AND o.sku <> '''' AND o.sku NOT LIKE ''amzn.%'' AND NOT EXISTS (SELECT 1 FROM db_amazon.fact_fee_line f WHERE f.sku=o.sku AND f.marketplace_id=o.marketplace_id AND f.amazon_auth_id=o.amazon_auth_id AND f.fee_code=''PURCHASE_COST'' AND f.stat_date=o.stat_date) GROUP BY o.sku, COALESCE(mp.point_name, o.marketplace_id)',
    remark = '近30天有销量的 SKU-站点，在利润事实层缺少当日采购成本指标（毛利按口径返回 NULL，不补零）。可在首页修复抽屉补录真实单位采购成本，写本地物料主档后自动重算利润并重建事实层。'
WHERE rule_code = 'PROFIT_COST_MISSING';

UPDATE db_amazon.t_dq_rule
SET rule_name = '利润指标缺失(头程/广告/结算超期)',
    rule_version = 'v2.0.0',
    check_sql = 'SELECT o.sku AS object_id, COALESCE(mp.point_name, o.marketplace_id) AS marketplace, MAX(o.asin) AS asin, CONCAT_WS('';'', IF(SUM(CASE WHEN NOT EXISTS (SELECT 1 FROM db_amazon.fact_fee_line f WHERE f.sku=o.sku AND f.marketplace_id=o.marketplace_id AND f.amazon_auth_id=o.amazon_auth_id AND f.fee_code=''HEAD_TRIP_COST'' AND f.stat_date=o.stat_date) THEN 1 ELSE 0 END)>0,''头程费用'',NULL), IF(MAX(CASE WHEN o.stat_date <= DATE_SUB(CURDATE(), INTERVAL 20 DAY) AND NOT EXISTS (SELECT 1 FROM db_amazon.fact_metric_daily m WHERE m.sku=o.sku AND m.marketplace_id=o.marketplace_id AND m.amazon_auth_id=o.amazon_auth_id AND m.stat_date=o.stat_date AND m.metric=''settlement_flag'') THEN 1 ELSE 0 END)>0,''结算数据(超20天未结算)'',NULL), IF(EXISTS (SELECT 1 FROM db_amazon.fact_fee_line fa WHERE fa.sku=o.sku AND fa.marketplace_id=o.marketplace_id AND fa.fee_code=''AD_TOTAL'' AND fa.stat_date>=DATE_SUB(CURDATE(),INTERVAL 30 DAY)) AND NOT EXISTS (SELECT 1 FROM db_amazon.fact_metric_daily ma WHERE ma.sku=o.sku AND ma.marketplace_id=o.marketplace_id AND ma.amazon_auth_id=o.amazon_auth_id AND ma.metric=''adTotalCost'' AND ma.stat_date>=DATE_SUB(CURDATE(),INTERVAL 30 DAY)),''广告费用'',NULL)) AS current_value, COUNT(DISTINCT o.stat_date) AS affected_count FROM db_amazon.fact_order_asin_day o LEFT JOIN db_amazon.t_marketplace mp ON mp.marketplaceId=o.marketplace_id WHERE o.stat_date >= DATE_SUB(CURDATE(), INTERVAL 30 DAY) AND o.sale_num > 0 AND o.sku IS NOT NULL AND o.sku <> '''' AND o.sku NOT LIKE ''amzn.%'' GROUP BY o.sku, o.marketplace_id, o.amazon_auth_id, mp.point_name HAVING current_value <> ''''',
    remark = '近30天有销量的 SKU-站点：缺头程费用、有广告花费但缺广告费用指标、或销售日超过20天仍无结算标志（排除正常结算时滞）。采购成本缺失由 P0 规则 PROFIT_COST_MISSING 单独列出；补齐源数据并重建事实层后下次扫描自动闭环。'
WHERE rule_code = 'PROFIT_DATA_INCOMPLETE';

UPDATE db_amazon.t_dq_rule
SET rule_name = '广告报表关键数据缺失(花费为空)',
    rule_version = 'v2.0.0',
    check_sql = 'SELECT pa.sku AS object_id, COALESCE(mp.point_name, '''') AS marketplace, MAX(pa.asin) AS asin, CONCAT(''近14天广告花费为空('', COUNT(*), ''行)'') AS current_value FROM db_amazon_adv.t_amz_adv_rpt2_sp_productads r JOIN db_amazon_adv.t_amz_adv_productads pa ON pa.adId = r.adId LEFT JOIN db_amazon_adv.t_amz_adv_profile pf ON pf.id = r.profileid LEFT JOIN db_amazon.t_marketplace mp ON mp.marketplaceId = pf.marketplaceId WHERE r.bydate >= DATE_SUB(CURDATE(), INTERVAL 14 DAY) AND r.cost IS NULL AND pa.sku IS NOT NULL AND pa.sku <> '''' AND pa.sku NOT LIKE ''amzn.%'' GROUP BY pa.sku, COALESCE(mp.point_name, '''')',
    remark = '近14天广告事实表 t_amz_adv_rpt2_sp_productads 中存在花费为空的行（按 adId 关联 productads 归因到 SKU）；需重新拉取对应日期广告报表。'
WHERE rule_code = 'AD_REPORT_DATA_MISSING';

UPDATE db_amazon.t_dq_rule
SET rule_name = '广告报表过期(近3天无数据)',
    rule_version = 'v2.0.0',
    check_sql = 'SELECT CAST(r.profileid AS CHAR) AS object_id, MAX(COALESCE(mp.point_name, '''')) AS marketplace, CAST(MAX(r.bydate) AS CHAR) AS current_value FROM db_amazon_adv.t_amz_adv_rpt2_sp_productads r LEFT JOIN db_amazon_adv.t_amz_adv_profile pf ON pf.id = r.profileid LEFT JOIN db_amazon.t_marketplace mp ON mp.marketplaceId = pf.marketplaceId GROUP BY r.profileid HAVING MAX(r.bydate) < DATE_SUB(CURDATE(), INTERVAL 3 DAY)',
    remark = '广告事实表按 profile 统计最近数据日期，超过3天未更新判定过期；需重新拉取广告报表。'
WHERE rule_code = 'AD_REPORT_STALE';

SELECT '=== DQ workbench complete migration applied ===' AS result;
