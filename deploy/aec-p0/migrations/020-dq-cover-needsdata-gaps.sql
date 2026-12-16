-- ============================================================================
-- DHC 补盲：把「标签引擎/补货/广告」的 NEEDS_DATA 与关键缺口纳入首页待完善
-- 目标库：db_amazon（t_dq_rule 所在库，与 41-dq-foundation 一致）
-- 背景（为什么首页没报错）：
--   /home 已替换为 DHC(views/amazon/dq/index.vue)，其待完善/问题数据只来自
--   t_dq_issue；而 t_dq_issue 只由 enabled=1 的 t_dq_rule 扫描产生。此前仅
--   4 条规则(PRODUCT_KEY_MISSING/PROFIT_COST_MISSING/SEASON_WEIGHT_RANGE/
--   AD_REPORT_STALE)。截图里 product_strategy 的 A/B/C/D/F 标签 NEEDS_DATA
--   是 P1StrategyServiceImpl.recalculate 算出的结果，写进 product_strategy_tags
--   等表，从不被任何 DQ 规则扫描，故首页看不到。
-- 本脚本新增 8 条只读检测规则，覆盖此前漏扫的缺口，全部 enabled=1。
-- 纪律：
--   1. check_sql 全部以 SELECT 开头，只 SELECT 不写业务数据（DqDetectEngine 校验）
--   2. object_id / marketplace / current_value / asin 为引擎识别别名，必须提供
--   3. 缺失留 NULL 不补零；影响范围按对象隔离，不扩大到全站
--   4. 幂等：INSERT ... WHERE NOT EXISTS(rule_code+version)，重复执行不重复建规则
--   5. 回滚脚本放 migrations/（rollback-020-...sql），不进 mysql-init 回放
-- ============================================================================
SET NAMES utf8mb4;

-- R1 标签引擎 NEEDS_DATA（截图所见 A/B/C/D/F 五维标签）----------------------
SET @n1=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='TAG_NEEDS_DATA' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (rule_code,rule_version,rule_name,domain_code,issue_type,severity,check_sql,count_sql,evidence_sql,repair_route,enabled,remark,created_at,updated_at)
SELECT 'TAG_NEEDS_DATA','v1.0','商品经营标签数据不足(NEEDS_DATA)','FORECAST','MISSING','P1',
 'SELECT t.sku AS object_id, t.marketplaceid AS marketplace, t.tag_code AS current_value, t.asin AS asin FROM db_amazon.product_strategy_tags t WHERE t.tag_code = ''NEEDS_DATA''',
 'SELECT COUNT(*) FROM db_amazon.product_strategy_tags WHERE tag_code = ''NEEDS_DATA''',
 'SELECT id,sku,asin,marketplaceid,dimension,tag_code,source,reason,rule_version,calc_time FROM db_amazon.product_strategy_tags WHERE tag_code = ''NEEDS_DATA''',
 '/amazon/profit/product-strategy',1,
 'P1标签引擎A/B/C/D/F任一维NEEDS_DATA:缺销量/库存/权重/主档目标;直接影响补货分档与广告决策标签',NOW(),NOW()
WHERE @n1=0;

-- R2 季节权重缺失(NULL=该月NEEDS_DATA；原 SEASON_WEIGHT_RANGE 只查越界漏掉 NULL) ----
SET @n2=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='SEASON_WEIGHT_MISSING' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (rule_code,rule_version,rule_name,domain_code,issue_type,severity,check_sql,count_sql,evidence_sql,repair_route,enabled,remark,created_at,updated_at)
SELECT 'SEASON_WEIGHT_MISSING','v1.0','季节权重缺失(影响补货季节因子)','FORECAST','MISSING','P1',
 'SELECT w.sku AS object_id, w.marketplaceid AS marketplace, w.asin AS asin, CONCAT(''missing:'', (w1 IS NULL)+(w2 IS NULL)+(w3 IS NULL)+(w4 IS NULL)+(w5 IS NULL)+(w6 IS NULL)+(w7 IS NULL)+(w8 IS NULL)+(w9 IS NULL)+(w10 IS NULL)+(w11 IS NULL)+(w12 IS NULL)) AS current_value FROM db_amazon.product_seasonality_weights w WHERE w1 IS NULL OR w2 IS NULL OR w3 IS NULL OR w4 IS NULL OR w5 IS NULL OR w6 IS NULL OR w7 IS NULL OR w8 IS NULL OR w9 IS NULL OR w10 IS NULL OR w11 IS NULL OR w12 IS NULL',
 'SELECT COUNT(*) FROM db_amazon.product_seasonality_weights WHERE w1 IS NULL OR w2 IS NULL OR w3 IS NULL OR w4 IS NULL OR w5 IS NULL OR w6 IS NULL OR w7 IS NULL OR w8 IS NULL OR w9 IS NULL OR w10 IS NULL OR w11 IS NULL OR w12 IS NULL',
 'SELECT sku,asin,marketplaceid,w1,w2,w3,w4,w5,w6,w7,w8,w9,w10,w11,w12,confidence,source,reason FROM db_amazon.product_seasonality_weights WHERE w1 IS NULL OR w6 IS NULL OR w12 IS NULL',
 '/amazon/sales/replenish3',1,
 '补货引擎 ReplenishAdviceEngine 依赖12月权重,缺月按NEUTRAL但须人工确认;NULL即缺口,不伪造100',NOW(),NOW()
WHERE @n2=0;

-- R3 补货销量基准缺失(近30天销量缺失/为0 -> 整行NEEDS_DATA,补货量无法算) -------
SET @n3=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='REPLENISH_SALES_MISSING' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (rule_code,rule_version,rule_name,domain_code,issue_type,severity,check_sql,count_sql,evidence_sql,repair_route,enabled,remark,created_at,updated_at)
SELECT 'REPLENISH_SALES_MISSING','v1.0','补货销量基准缺失(补货量无法计算)','FORECAST','MISSING','P0',
 'SELECT r.sku AS object_id, r.marketplaceid AS marketplace, r.asin AS asin, CAST(r.sales_month AS CHAR) AS current_value FROM db_amazon.t_replenish_result r WHERE r.sku IS NOT NULL AND r.sku <> '''' AND (r.sales_month IS NULL OR r.sales_month = 0) AND EXISTS (SELECT 1 FROM db_amazon.t_replenish_result x WHERE x.sku=r.sku AND x.marketplaceid=r.marketplaceid AND (IFNULL(x.fba_available,0)>0 OR IFNULL(x.available_for_sale,0)>0 OR IFNULL(x.fba_reserved,0)>0 OR IFNULL(x.fba_inbound_working,0)>0 OR IFNULL(x.fba_inbound_shipped,0)>0 OR IFNULL(x.fba_inbound_received,0)>0 OR IFNULL(x.oversea_to_fba_qty,0)>0 OR IFNULL(x.purchase_onway,0)>0))',
 'SELECT COUNT(*) FROM db_amazon.t_replenish_result r WHERE r.sku IS NOT NULL AND r.sku <> '''' AND (r.sales_month IS NULL OR r.sales_month = 0) AND EXISTS (SELECT 1 FROM db_amazon.t_replenish_result x WHERE x.sku=r.sku AND x.marketplaceid=r.marketplaceid AND (IFNULL(x.fba_available,0)>0 OR IFNULL(x.available_for_sale,0)>0 OR IFNULL(x.fba_reserved,0)>0 OR IFNULL(x.fba_inbound_working,0)>0 OR IFNULL(x.fba_inbound_shipped,0)>0 OR IFNULL(x.fba_inbound_received,0)>0 OR IFNULL(x.oversea_to_fba_qty,0)>0 OR IFNULL(x.purchase_onway,0)>0))',
 'SELECT r.sku,r.asin,r.marketplaceid,r.sales_month,r.avg_sales,r.cover_days,r.data_enough FROM db_amazon.t_replenish_result r WHERE (r.sales_month IS NULL OR r.sales_month = 0) AND EXISTS (SELECT 1 FROM db_amazon.t_replenish_result x WHERE x.sku=r.sku AND x.marketplaceid=r.marketplaceid AND (IFNULL(x.fba_available,0)>0 OR IFNULL(x.available_for_sale,0)>0 OR IFNULL(x.fba_reserved,0)>0 OR IFNULL(x.fba_inbound_working,0)>0 OR IFNULL(x.fba_inbound_shipped,0)>0 OR IFNULL(x.fba_inbound_received,0)>0 OR IFNULL(x.oversea_to_fba_qty,0)>0 OR IFNULL(x.purchase_onway,0)>0))',
 '/amazon/sales/replenish3',1,
 'DemandForecastEngine/ReplenishAdviceEngine: 无有效月销量基准->整行NEEDS_DATA,forecast/suggest_qty留NULL不补零;补录方向:核对订单/销量报表同步',NOW(),NOW()
WHERE @n3=0;

-- R4 需求预测无基准(forecast_30 NULL / data_enough=0) ------------------------
SET @n4=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='FORECAST_NO_BASE' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (rule_code,rule_version,rule_name,domain_code,issue_type,severity,check_sql,count_sql,evidence_sql,repair_route,enabled,remark,created_at,updated_at)
SELECT 'FORECAST_NO_BASE','v1.0','需求预测NEEDS_DATA(无有效基准)','FORECAST','MISSING','P1',
 'SELECT f.sku AS object_id, f.marketplaceid AS marketplace, f.asin AS asin, f.reason AS current_value FROM db_amazon.product_demand_forecasts f WHERE f.sku IS NOT NULL AND f.sku <> '''' AND (f.forecast_30 IS NULL OR f.data_enough = 0)',
 'SELECT COUNT(*) FROM db_amazon.product_demand_forecasts WHERE sku IS NOT NULL AND sku <> '''' AND (forecast_30 IS NULL OR data_enough = 0)',
 'SELECT sku,asin,marketplaceid,sales_today,sales_seven,sales_fifteen,sales_month,forecast_30,confidence,data_enough,reason FROM db_amazon.product_demand_forecasts WHERE forecast_30 IS NULL OR data_enough = 0',
 '/amazon/sales/replenish3',1,
 '补货数量/季节预测依赖forecast_30;无基准留NULL不补零,低基数月销<30禁止放大',NOW(),NOW()
WHERE @n4=0;

-- R5 库存健康 NEEDS_DATA(无有效销量/覆盖天数) --------------------------------
SET @n5=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='INVENTORY_HEALTH_NEEDS_DATA' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (rule_code,rule_version,rule_name,domain_code,issue_type,severity,check_sql,count_sql,evidence_sql,repair_route,enabled,remark,created_at,updated_at)
SELECT 'INVENTORY_HEALTH_NEEDS_DATA','v1.0','库存健康分档NEEDS_DATA','INVENTORY','MISSING','P1',
 'SELECT h.sku AS object_id, h.marketplaceid AS marketplace, h.asin AS asin, h.health_status AS current_value FROM db_amazon.product_inventory_health h WHERE (h.health_status = ''NEEDS_DATA'' OR h.data_enough = 0) AND h.sku NOT LIKE ''amzn.gr.%'' AND (h.asin IS NULL OR h.asin NOT LIKE ''amzn.gr.%'')',
 'SELECT COUNT(*) FROM db_amazon.product_inventory_health WHERE (health_status = ''NEEDS_DATA'' OR data_enough = 0) AND sku NOT LIKE ''amzn.gr.%'' AND (asin IS NULL OR asin NOT LIKE ''amzn.gr.%'')',
 'SELECT sku,asin,marketplaceid,sales_month,fba_available,cover_days,health_status,data_enough,calc_version,calc_time FROM db_amazon.product_inventory_health WHERE (health_status = ''NEEDS_DATA'' OR data_enough = 0) AND sku NOT LIKE ''amzn.gr.%'' AND (asin IS NULL OR asin NOT LIKE ''amzn.gr.%'')',
 '/amazon/sales/replenish3',1,
 'B维库存健康标签=NEEDS_DATA;无有效销量/覆盖天数不可靠分档,不补零;影响补货优先级',NOW(),NOW()
WHERE @n5=0;

-- R6 经营主档目标未配置(F维NEEDS_DATA) ---------------------------------------
SET @n6=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='STRATEGY_GOAL_MISSING' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (rule_code,rule_version,rule_name,domain_code,issue_type,severity,check_sql,count_sql,evidence_sql,repair_route,enabled,remark,created_at,updated_at)
SELECT 'STRATEGY_GOAL_MISSING','v1.0','经营目标未配置(F维NEEDS_DATA)','PRODUCT','MISSING','P2',
 'SELECT r.sku AS object_id, r.marketplaceid AS marketplace, r.asin AS asin, ''goal未配置'' AS current_value FROM db_amazon.t_replenish_result r LEFT JOIN db_amazon.product_strategy_profile p ON p.sku = r.sku AND p.marketplaceid = r.marketplaceid WHERE r.sku IS NOT NULL AND r.sku <> '''' AND (p.goal IS NULL OR p.goal = '''')',
 'SELECT COUNT(*) FROM db_amazon.t_replenish_result r LEFT JOIN db_amazon.product_strategy_profile p ON p.sku=r.sku AND p.marketplaceid=r.marketplaceid WHERE r.sku IS NOT NULL AND r.sku <> '''' AND (p.goal IS NULL OR p.goal = '''')',
 'SELECT r.sku,r.asin,r.marketplaceid,p.owner,p.goal FROM db_amazon.t_replenish_result r LEFT JOIN db_amazon.product_strategy_profile p ON p.sku=r.sku AND p.marketplaceid=r.marketplaceid WHERE p.goal IS NULL OR p.goal = ''''',
 '/amazon/profit/product-strategy',1,
 'F维经营目标由主档goal配置,缺省NEEDS_DATA;影响P2广告决策/清仓策略方向',NOW(),NOW()
WHERE @n6=0;

-- R7 商品上架日期缺失(A维生命周期NEEDS_DATA) ---------------------------------
SET @n7=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='PRODUCT_OPEN_DATE_MISSING' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (rule_code,rule_version,rule_name,domain_code,issue_type,severity,check_sql,count_sql,evidence_sql,repair_route,enabled,remark,created_at,updated_at)
SELECT 'PRODUCT_OPEN_DATE_MISSING','v1.0','商品上架日期缺失(生命周期NEEDS_DATA)','PRODUCT','MISSING','P2',
 'SELECT p.sku AS object_id, p.marketplaceid AS marketplace, p.asin AS asin, p.name AS current_value FROM db_amazon.t_product_info p WHERE p.sku IS NOT NULL AND p.sku <> '''' AND p.openDate IS NULL AND LOWER(p.sku) NOT LIKE ''amzn.gr.%'' AND (p.asin IS NULL OR LOWER(p.asin) NOT LIKE ''amzn.gr.%'')',
 'SELECT COUNT(*) FROM db_amazon.t_product_info WHERE sku IS NOT NULL AND sku <> '''' AND openDate IS NULL AND LOWER(sku) NOT LIKE ''amzn.gr.%'' AND (asin IS NULL OR LOWER(asin) NOT LIKE ''amzn.gr.%'')',
 'SELECT id,sku,asin,marketplaceid,name,openDate,createdate FROM db_amazon.t_product_info WHERE openDate IS NULL AND LOWER(sku) NOT LIKE ''amzn.gr.%'' AND (asin IS NULL OR LOWER(asin) NOT LIKE ''amzn.gr.%'')',
 '/amazon/product/list',1,
 'A维生命周期标签按上架天数+月销判断,openDate缺失->NEEDS_DATA;影响新品/衰退期补货策略',NOW(),NOW()
WHERE @n7=0;

-- R8 广告报表数据缺失(广告决策数据缺口) ---------------------------------------
SET @n8=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='AD_REPORT_DATA_MISSING' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (rule_code,rule_version,rule_name,domain_code,issue_type,severity,check_sql,count_sql,evidence_sql,repair_route,enabled,remark,created_at,updated_at)
SELECT 'AD_REPORT_DATA_MISSING','v1.0','广告报表关键数据缺失','ADV','MISSING','P1',
 'SELECT a.sku AS object_id, a.marketplaceid AS marketplace, a.asin AS asin, ''广告报表无销量/花费'' AS current_value FROM db_amazon.t_amz_advert_report a WHERE a.sku IS NOT NULL AND a.sku <> '''' AND (a.totalsales IS NULL AND a.spend IS NULL) GROUP BY a.sku, a.marketplaceid, a.asin',
 'SELECT COUNT(DISTINCT sku) FROM db_amazon.t_amz_advert_report WHERE sku IS NOT NULL AND sku <> '''' AND totalsales IS NULL AND spend IS NULL',
 'SELECT sku,asin,marketplaceid,bydate,totalsales,spend,impressions,clicks FROM db_amazon.t_amz_advert_report WHERE totalsales IS NULL AND spend IS NULL',
 '/amazon/adv/advertReport',1,
 '广告决策(AdStrategyDecisionService)缺销量/花费关键输入->BLOCKED/NEEDS_DATA;不臆造广告数据',NOW(),NOW()
WHERE @n8=0;

SELECT '=== DHC cover-NEEDS_DATA-gaps rules applied (idempotent) ===' AS result;
SELECT rule_code, enabled, domain_code, severity FROM db_amazon.t_dq_rule ORDER BY domain_code, rule_code;
