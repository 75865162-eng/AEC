-- DHC：R3 补货销量基准缺失(REPLENISH_SALES_MISSING) 规则只报"有库存或在途"的 SKU（受控手动执行，不进自动链路）
-- ============================================================
-- 背景（2026-12-17 生产只读审计）：
--   020 新增的 R3 规则 check_sql 只判 t_replenish_result.sales_month IS NULL/0，
--   命中 1871 行；其中大量 SKU 既无 FBA 库存、也无在途/海外仓/采购在途——
--   这些 SKU 手里没货、根本不需要补货决策，报"补货量无法计算"是误报，
--   且作为 P0 顶在首页，淹没真正该处理的问题。
--   只读核实：360 条 OPEN 命中中，232 条无任何库存/在途信号（误报），
--             128 条有库存/在途但缺销量（真正该关注）。
--   用户决定：R3 规则加"有库存或在途"过滤，只报真正需要补货决策的 SKU。
--
-- 处置（受控手动执行，缺一不可）：
--   1) 修正 R3 的 check_sql / count_sql / evidence_sql，加 EXISTS 库存/在途过滤
--      （8 个信号字段任一 >0：fba_available / available_for_sale / fba_reserved /
--        fba_inbound_working / fba_inbound_shipped / fba_inbound_received /
--        oversea_to_fba_qty / purchase_onway），防止下次扫描再把无货 SKU 扫上首页。
--   2) 清除 R3 下已生成的、无库存/在途的 OPEN 问题；删除前备份到时间戳 _bak 表，可回滚。
--      判定按 issue 维度用 NOT EXISTS（避免补货结果表多场景行 JOIN 放大误删）。
--   3) 不改任何商品/补货业务数据；检测 SQL 仍为只读 SELECT。
--
-- 可复用性：过滤条件固化在 t_dq_rule 规则 SQL 中，所有扫描入口（手动 /dataAnalysis
--   定时 / 定时 Quartz）都读该表，扫描一次改永久生效，不会再产生同类误报。
-- 幂等：规则 SQL 为常量 UPDATE；备份表 IF NOT EXISTS；DELETE 重复执行影响 0 行。
-- 回滚：执行 rollback-023-dq-replenish-sales-stock-filter.sql。
SET NAMES utf8mb4;

-- 0) 前置核对：R3 当前 OPEN 中无库存/在途（将被清除）的数量
SELECT 'R3_OPEN_nostock_before' AS item, COUNT(*) AS c
FROM db_amazon.t_dq_issue i
WHERE i.rule_code = 'REPLENISH_SALES_MISSING' AND i.issue_status = 'OPEN'
  AND NOT EXISTS (
    SELECT 1 FROM db_amazon.t_replenish_result r
    WHERE r.sku = i.object_id AND r.marketplaceid = i.marketplace
      AND (IFNULL(r.fba_available,0)>0 OR IFNULL(r.available_for_sale,0)>0 OR IFNULL(r.fba_reserved,0)>0
           OR IFNULL(r.fba_inbound_working,0)>0 OR IFNULL(r.fba_inbound_shipped,0)>0 OR IFNULL(r.fba_inbound_received,0)>0
           OR IFNULL(r.oversea_to_fba_qty,0)>0 OR IFNULL(r.purchase_onway,0)>0)
  );

-- 1) 备份将被清除的无库存/在途 OPEN 问题（幂等，保留原始记录供回滚/审计）
CREATE TABLE IF NOT EXISTS db_amazon.t_dq_issue_r3_nostock_bak_20261217 AS
SELECT i.* FROM db_amazon.t_dq_issue i
WHERE i.rule_code = 'REPLENISH_SALES_MISSING' AND i.issue_status = 'OPEN'
  AND NOT EXISTS (
    SELECT 1 FROM db_amazon.t_replenish_result r
    WHERE r.sku = i.object_id AND r.marketplaceid = i.marketplace
      AND (IFNULL(r.fba_available,0)>0 OR IFNULL(r.available_for_sale,0)>0 OR IFNULL(r.fba_reserved,0)>0
           OR IFNULL(r.fba_inbound_working,0)>0 OR IFNULL(r.fba_inbound_shipped,0)>0 OR IFNULL(r.fba_inbound_received,0)>0
           OR IFNULL(r.oversea_to_fba_qty,0)>0 OR IFNULL(r.purchase_onway,0)>0)
  );

-- 2) 修正 R3 三条 SQL：加"有库存或在途"EXISTS 过滤（与 020 源文件保持一致）
UPDATE db_amazon.t_dq_rule
SET check_sql = 'SELECT r.sku AS object_id, r.marketplaceid AS marketplace, r.asin AS asin, CAST(r.sales_month AS CHAR) AS current_value FROM db_amazon.t_replenish_result r WHERE r.sku IS NOT NULL AND r.sku <> '''' AND (r.sales_month IS NULL OR r.sales_month = 0) AND EXISTS (SELECT 1 FROM db_amazon.t_replenish_result x WHERE x.sku=r.sku AND x.marketplaceid=r.marketplaceid AND (IFNULL(x.fba_available,0)>0 OR IFNULL(x.available_for_sale,0)>0 OR IFNULL(x.fba_reserved,0)>0 OR IFNULL(x.fba_inbound_working,0)>0 OR IFNULL(x.fba_inbound_shipped,0)>0 OR IFNULL(x.fba_inbound_received,0)>0 OR IFNULL(x.oversea_to_fba_qty,0)>0 OR IFNULL(x.purchase_onway,0)>0)) /* STOCK_FILTER_20261217 */',
    count_sql = 'SELECT COUNT(*) FROM db_amazon.t_replenish_result r WHERE r.sku IS NOT NULL AND r.sku <> '''' AND (r.sales_month IS NULL OR r.sales_month = 0) AND EXISTS (SELECT 1 FROM db_amazon.t_replenish_result x WHERE x.sku=r.sku AND x.marketplaceid=r.marketplaceid AND (IFNULL(x.fba_available,0)>0 OR IFNULL(x.available_for_sale,0)>0 OR IFNULL(x.fba_reserved,0)>0 OR IFNULL(x.fba_inbound_working,0)>0 OR IFNULL(x.fba_inbound_shipped,0)>0 OR IFNULL(x.fba_inbound_received,0)>0 OR IFNULL(x.oversea_to_fba_qty,0)>0 OR IFNULL(x.purchase_onway,0)>0))',
    evidence_sql = 'SELECT r.sku,r.asin,r.marketplaceid,r.sales_month,r.avg_sales,r.cover_days,r.data_enough FROM db_amazon.t_replenish_result r WHERE (r.sales_month IS NULL OR r.sales_month = 0) AND EXISTS (SELECT 1 FROM db_amazon.t_replenish_result x WHERE x.sku=r.sku AND x.marketplaceid=r.marketplaceid AND (IFNULL(x.fba_available,0)>0 OR IFNULL(x.available_for_sale,0)>0 OR IFNULL(x.fba_reserved,0)>0 OR IFNULL(x.fba_inbound_working,0)>0 OR IFNULL(x.fba_inbound_shipped,0)>0 OR IFNULL(x.fba_inbound_received,0)>0 OR IFNULL(x.oversea_to_fba_qty,0)>0 OR IFNULL(x.purchase_onway,0)>0))',
    remark = 'DemandForecastEngine/ReplenishAdviceEngine: 无有效月销量基准->整行NEEDS_DATA,forecast/suggest_qty留NULL不补零;仅报有库存或在途(fba/可用/预留/各inbound/海外仓/采购在途)的SKU,无货SKU不报;补录方向:核对订单/销量报表同步',
    updated_at = NOW()
WHERE rule_code = 'REPLENISH_SALES_MISSING';

-- 3) 清除 R3 下无库存/在途的 OPEN 问题（备份已在步骤1；按 issue_key 精确删除）
DELETE FROM db_amazon.t_dq_issue
WHERE issue_key IN (SELECT issue_key FROM db_amazon.t_dq_issue_r3_nostock_bak_20261217);

-- 4) 校验输出
SELECT 'R3_sql_stock_filter' AS item,
       (SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='REPLENISH_SALES_MISSING' AND check_sql LIKE '%STOCK_FILTER_20261217%') AS ok;
SELECT 'issue_backup_rows' AS item, (SELECT COUNT(*) FROM db_amazon.t_dq_issue_r3_nostock_bak_20261217) AS cnt;
SELECT 'R3_OPEN_remaining' AS item, COUNT(*) AS cnt
FROM db_amazon.t_dq_issue WHERE rule_code='REPLENISH_SALES_MISSING' AND issue_status='OPEN';

SELECT '=== DHC replenish-sales stock filter applied ===' AS result;
