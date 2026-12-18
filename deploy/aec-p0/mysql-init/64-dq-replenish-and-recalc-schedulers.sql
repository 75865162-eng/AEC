-- 64-dq-replenish-and-recalc-schedulers.sql
-- 1) 收紧 DQ 规则 REPLENISH_SALES_MISSING（补货销量基准缺失）：
--    加拿大(A2EUQ1WTGCTBG2)/墨西哥(A1AM78C64UM0Y8) 历史库存多为美国站镜像库存，从未发过 FBA 货、
--    也无真实销售记录，却因有库存数被报“销量基准缺失”，在工作台形成大量无效告警。
--    新口径：CA/MX 仅当该 SKU+站点有真实历史销量(fact_order_asin_day.sale_num<>0)或发货记录(shipped_t30/60/90>0)
--    才参与告警（已发过 FBA 货的加拿大/墨西哥产品仍会保留）；美国站及其它站点口径不变。
-- 2) 新增每日定时任务：
--    - AEC-SYNC-STRATEGY-RECALC：每日 08:45 重算库存健康分档与经营标签(A/B/C/F)（原仅手工接口，计算时间停在 12-12）
--    - AEC-SYNC-PROFIT-V2-RECALC：每日 08:50 重算统一利润 v2 并写入权威版本（原仅手工接口，结果停在 12-15）
-- 幂等：UPDATE 规则可重复执行；Quartz 按 name 判重，id 取 MAX(id)+1。
SET NAMES utf8mb4;

-- 1) DQ 规则 REPLENISH_SALES_MISSING 排除从未发货的 CA/MX 镜像库存
UPDATE db_amazon.t_dq_rule
SET rule_version = 'v1.1',
    check_sql = 'SELECT r.sku AS object_id, r.marketplaceid AS marketplace, r.asin AS asin, CAST(r.sales_month AS CHAR) AS current_value FROM db_amazon.t_replenish_result r WHERE r.sku IS NOT NULL AND r.sku <> '''' AND (r.sales_month IS NULL OR r.sales_month = 0) AND EXISTS (SELECT 1 FROM db_amazon.t_replenish_result x WHERE x.sku=r.sku AND x.marketplaceid=r.marketplaceid AND (IFNULL(x.fba_available,0)>0 OR IFNULL(x.available_for_sale,0)>0 OR IFNULL(x.fba_reserved,0)>0 OR IFNULL(x.fba_inbound_working,0)>0 OR IFNULL(x.fba_inbound_shipped,0)>0 OR IFNULL(x.fba_inbound_received,0)>0 OR IFNULL(x.oversea_to_fba_qty,0)>0 OR IFNULL(x.purchase_onway,0)>0)) AND (r.marketplaceid NOT IN (''A2EUQ1WTGCTBG2'',''A1AM78C64UM0Y8'') OR EXISTS (SELECT 1 FROM db_amazon.fact_order_asin_day f WHERE f.sku=r.sku AND f.marketplace_id=r.marketplaceid AND f.sale_num <> 0) OR IFNULL(r.shipped_t90,0)>0 OR IFNULL(r.shipped_t60,0)>0 OR IFNULL(r.shipped_t30,0)>0) /* CA_MX_REAL_SHIP_FILTER_20261219 */',
    count_sql = 'SELECT COUNT(*) FROM db_amazon.t_replenish_result r WHERE r.sku IS NOT NULL AND r.sku <> '''' AND (r.sales_month IS NULL OR r.sales_month = 0) AND EXISTS (SELECT 1 FROM db_amazon.t_replenish_result x WHERE x.sku=r.sku AND x.marketplaceid=r.marketplaceid AND (IFNULL(x.fba_available,0)>0 OR IFNULL(x.available_for_sale,0)>0 OR IFNULL(x.fba_reserved,0)>0 OR IFNULL(x.fba_inbound_working,0)>0 OR IFNULL(x.fba_inbound_shipped,0)>0 OR IFNULL(x.fba_inbound_received,0)>0 OR IFNULL(x.oversea_to_fba_qty,0)>0 OR IFNULL(x.purchase_onway,0)>0)) AND (r.marketplaceid NOT IN (''A2EUQ1WTGCTBG2'',''A1AM78C64UM0Y8'') OR EXISTS (SELECT 1 FROM db_amazon.fact_order_asin_day f WHERE f.sku=r.sku AND f.marketplace_id=r.marketplaceid AND f.sale_num <> 0) OR IFNULL(r.shipped_t90,0)>0 OR IFNULL(r.shipped_t60,0)>0 OR IFNULL(r.shipped_t30,0)>0)',
    evidence_sql = 'SELECT r.sku,r.asin,r.marketplaceid,r.sales_month,r.avg_sales,r.cover_days,r.data_enough FROM db_amazon.t_replenish_result r WHERE r.sku IS NOT NULL AND r.sku <> '''' AND (r.sales_month IS NULL OR r.sales_month = 0) AND EXISTS (SELECT 1 FROM db_amazon.t_replenish_result x WHERE x.sku=r.sku AND x.marketplaceid=r.marketplaceid AND (IFNULL(x.fba_available,0)>0 OR IFNULL(x.available_for_sale,0)>0 OR IFNULL(x.fba_reserved,0)>0 OR IFNULL(x.fba_inbound_working,0)>0 OR IFNULL(x.fba_inbound_shipped,0)>0 OR IFNULL(x.fba_inbound_received,0)>0 OR IFNULL(x.oversea_to_fba_qty,0)>0 OR IFNULL(x.purchase_onway,0)>0)) AND (r.marketplaceid NOT IN (''A2EUQ1WTGCTBG2'',''A1AM78C64UM0Y8'') OR EXISTS (SELECT 1 FROM db_amazon.fact_order_asin_day f WHERE f.sku=r.sku AND f.marketplace_id=r.marketplaceid AND f.sale_num <> 0) OR IFNULL(r.shipped_t90,0)>0 OR IFNULL(r.shipped_t60,0)>0 OR IFNULL(r.shipped_t30,0)>0)'
WHERE rule_code = 'REPLENISH_SALES_MISSING';

-- 2) 库存健康分档+经营标签 每日自动重算（08:45，补货/预测重算之后）
INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT m.max_id + 1, 'AEC-SYNC-STRATEGY-RECALC', 'aec-sync', '#', 5,
       UNHEX('E6AF8FE697A5E9878DE7AE97E5BA93E5AD98E581A5E5BAB7E58886E6A1A3E4B88EE7BB8FE890A5E6A087E7ADBE28412F422F432F46292CE8A1A5E8B4A7E4B88EE9A284E6B58BE9878DE7AE97E5908EE887AAE58AA8E68993E6A087'),
       '0 45 8 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/strategy/recalculate-scheduled', b'0', NOW()
FROM (SELECT COALESCE(MAX(`id`), 302) AS max_id FROM db_admin.t_sys_quartz_task) m
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-STRATEGY-RECALC');

-- 3) 统一利润 v2 每日自动重算（08:50，写权威版本 v2.0.0-p0-needsdata）
INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT m.max_id + 1, 'AEC-SYNC-PROFIT-V2-RECALC', 'aec-sync', '#', 5,
       UNHEX('E6AF8FE697A5E9878DE7AE97E7BB9FE4B880E588A9E6B6A6763228E69CACE59CB0E98787E8B4AD2FE5A4B4E7A88BE5859CE5BA95E68A98E7AE97E5908EE58E9FE59CB0E58699E69D83E5A881E78988E69CAC29'),
       '0 50 8 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/profit/v2/recalculate-scheduled', b'0', NOW()
FROM (SELECT COALESCE(MAX(`id`), 302) AS max_id FROM db_admin.t_sys_quartz_task) m
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-PROFIT-V2-RECALC');
