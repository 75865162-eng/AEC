-- ============================================================================
-- AEC 全站数据质量与状态监测中心（Data Health Center）P0-1 基础设施
-- 幂等：全部 CREATE TABLE IF NOT EXISTS + INSERT ... WHERE NOT EXISTS
-- 库：全部落 db_amazon（与数据自愈 t_sys_data_heal_* 同库，只读跨库引用业务表）
-- 纪律：金额/数量用字符串语义(VARCHAR/DECIMAL)保留原始精度；缺失一律 NULL 不补 0；
--       租户/店铺/站点隔离字段齐全；实际代码公式与业务期望公式分列且未核实的标 UNVERIFIED。
-- 迁移通道：migrate.sh 会自动执行本文件并按 SHA256 记入 db_admin.schema_migrations。
-- 回滚脚本放 migrations/ 目录（不放本目录），避免被自动回放。
-- ============================================================================
SET NAMES utf8mb4;

-- 1) 统一问题主表 ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS db_amazon.t_dq_issue (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `issue_key` VARCHAR(64) NOT NULL COMMENT '幂等键: MD5(tenant|rule_code|object_type|object_id|field_code)，避免重复生成',
  `rule_code` VARCHAR(64) NOT NULL COMMENT '规则编码',
  `rule_version` VARCHAR(32) DEFAULT NULL COMMENT '规则版本',
  `tenant_id` VARCHAR(64) DEFAULT NULL COMMENT '租户',
  `seller_account_id` VARCHAR(64) DEFAULT NULL COMMENT '卖家账号',
  `marketplace` VARCHAR(32) DEFAULT NULL COMMENT '站点(marketplaceid)',
  `domain_code` VARCHAR(32) DEFAULT NULL COMMENT '业务域: PRODUCT/ORDER/FINANCE/PROFIT/ADV/INVENTORY/LOGISTICS/PURCHASE/FORECAST',
  `object_type` VARCHAR(64) DEFAULT NULL COMMENT '对象类型: SKU/ASIN/ORDER/SETTLEMENT/CAMPAIGN...',
  `object_id` VARCHAR(128) DEFAULT NULL COMMENT '对象标识(真实业务主键, 通常为SKU)',
  `asin` VARCHAR(64) DEFAULT NULL COMMENT 'ASIN(商品域问题定位用; 源表无ASIN时保持NULL不臆造)',
  `field_code` VARCHAR(64) DEFAULT NULL COMMENT '问题字段',
  `issue_type` VARCHAR(32) NOT NULL COMMENT 'MISSING/INVALID/OUT_OF_RANGE/DUPLICATE/RELATION_ERROR/STALE/RECONCILIATION/FORMULA_ERROR/SYNC_ERROR/SEMANTIC_ERROR',
  `severity` VARCHAR(8) NOT NULL COMMENT 'P0/P1/P2/P3',
  `issue_status` VARCHAR(24) NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/IN_PROGRESS/RESOLVED/IGNORED',
  `issue_title` VARCHAR(255) DEFAULT NULL,
  `issue_description` TEXT DEFAULT NULL,
  `current_value` VARCHAR(512) DEFAULT NULL COMMENT '当前实际值(字符串保留原始精度)',
  `expected_value` VARCHAR(512) DEFAULT NULL COMMENT '期望值',
  `affected_count` INT DEFAULT NULL COMMENT '受影响记录数; NULL=未统计(不补0)',
  `affected_amount` VARCHAR(64) DEFAULT NULL COMMENT '受影响金额(字符串); NULL=不适用',
  `currency` VARCHAR(8) DEFAULT NULL COMMENT '币种',
  `first_detected_at` DATETIME DEFAULT NULL,
  `last_detected_at` DATETIME DEFAULT NULL,
  `last_verified_at` DATETIME DEFAULT NULL,
  `recurrence_count` INT NOT NULL DEFAULT 0 COMMENT '复发次数(问题修复后再次出现则+1)',
  `assigned_user_id` VARCHAR(64) DEFAULT NULL COMMENT '责任人',
  `repair_route` VARCHAR(255) DEFAULT NULL COMMENT '修复入口路由',
  `created_at` DATETIME DEFAULT NULL,
  `updated_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_issue_key` (`issue_key`),
  KEY `idx_status_severity` (`issue_status`,`severity`),
  KEY `idx_domain_type` (`domain_code`,`object_type`),
  KEY `idx_asin` (`asin`),
  KEY `idx_marketplace` (`marketplace`),
  KEY `idx_rule` (`rule_code`,`rule_version`),
  KEY `idx_detected` (`last_detected_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='DHC统一问题主表';

-- 2) 问题证据明细表(可追溯到源头,聚合不丢明细) ------------------------------
CREATE TABLE IF NOT EXISTS db_amazon.t_dq_issue_evidence (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `issue_key` VARCHAR(64) NOT NULL COMMENT '关联 t_dq_issue.issue_key',
  `ref_object_type` VARCHAR(64) DEFAULT NULL COMMENT '证据对象类型: TABLE/API',
  `ref_object_id` VARCHAR(128) DEFAULT NULL COMMENT '证据对象标识(具体记录主键)',
  `raw_source` VARCHAR(255) DEFAULT NULL COMMENT '原始来源: 库.表.字段 或 API 名称',
  `raw_value` VARCHAR(1000) DEFAULT NULL COMMENT '原始值(不加工)',
  `note` VARCHAR(512) DEFAULT NULL,
  `created_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_issue_key` (`issue_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='DHC问题证据明细表';

-- 3) 公式/指标字典(实际代码公式 vs 业务期望公式) -----------------------------
CREATE TABLE IF NOT EXISTS db_amazon.t_dq_formula_dict (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `metric_code` VARCHAR(64) NOT NULL,
  `metric_name` VARCHAR(128) DEFAULT NULL,
  `domain_code` VARCHAR(32) DEFAULT NULL,
  `actual_formula` TEXT DEFAULT NULL COMMENT '代码实际执行的公式(逐字来自代码)',
  `expected_formula` TEXT DEFAULT NULL COMMENT '业务期望公式',
  `calc_version` VARCHAR(64) DEFAULT NULL COMMENT '代码版本标记',
  `verify_status` VARCHAR(16) NOT NULL DEFAULT 'UNVERIFIED' COMMENT 'VERIFIED=已与代码核对 / UNVERIFIED=未核实,禁止标为系统生效',
  `depends_fields` VARCHAR(1000) DEFAULT NULL COMMENT '依赖字段',
  `data_source` VARCHAR(512) DEFAULT NULL COMMENT '数据来源(库.表 / 引擎)',
  `granularity` VARCHAR(32) DEFAULT NULL COMMENT '计算粒度 SKU/ASIN/PARENT/MONTH',
  `statistical_period` VARCHAR(32) DEFAULT NULL COMMENT '统计周期',
  `currency_unit` VARCHAR(32) DEFAULT NULL COMMENT '币种及单位',
  `null_rule` VARCHAR(255) DEFAULT NULL COMMENT '空值规则',
  `zero_div_rule` VARCHAR(255) DEFAULT NULL COMMENT '除零规则',
  `remark` VARCHAR(512) DEFAULT NULL,
  `effective_at` DATETIME DEFAULT NULL,
  `modifier` VARCHAR(64) DEFAULT NULL,
  `created_at` DATETIME DEFAULT NULL,
  `updated_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_metric_code` (`metric_code`),
  KEY `idx_domain` (`domain_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='DHC公式指标字典';

-- 4) API->DB 数据链路记录(区分未返回/映射失败/落库失败/计算未使用) ----------
CREATE TABLE IF NOT EXISTS db_amazon.t_dq_sync_chain (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `task_name` VARCHAR(64) NOT NULL COMMENT 'Quartz任务名(真实任务名)',
  `api_name` VARCHAR(128) DEFAULT NULL,
  `tenant_id` VARCHAR(64) DEFAULT NULL,
  `seller_account_id` VARCHAR(64) DEFAULT NULL,
  `shop_name` VARCHAR(128) DEFAULT NULL,
  `marketplace` VARCHAR(32) DEFAULT NULL,
  `request_time` DATETIME DEFAULT NULL,
  `request_params` VARCHAR(1000) DEFAULT NULL,
  `page_status` VARCHAR(32) DEFAULT NULL COMMENT '分页状态',
  `api_return_count` INT DEFAULT NULL COMMENT 'API返回记录数; NULL=API未返回/未知(不补0)',
  `parsed_count` INT DEFAULT NULL COMMENT '解析成功数',
  `map_failed_count` INT DEFAULT NULL COMMENT '映射失败数',
  `persisted_count` INT DEFAULT NULL COMMENT '落库成功数',
  `duplicate_count` INT DEFAULT NULL COMMENT '重复数',
  `persist_failed_count` INT DEFAULT NULL COMMENT '落库失败数',
  `calc_used` VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN' COMMENT '计算是否使用: 0/1/UNKNOWN',
  `last_success_at` DATETIME DEFAULT NULL,
  `error_message` VARCHAR(1000) DEFAULT NULL,
  `created_at` DATETIME DEFAULT NULL,
  `updated_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (id),
  KEY `idx_task_time` (`task_name`, `request_time`),
  KEY `idx_marketplace` (`marketplace`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='API到数据库链路分段监测';

-- 5) 检测规则表(通用,版本化; 不复用 t_sys_data_heal_rule 因其语义为自愈重拉且缺 issue_type/severity) ----
CREATE TABLE IF NOT EXISTS db_amazon.t_dq_rule (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `rule_code` VARCHAR(64) NOT NULL,
  `rule_version` VARCHAR(32) NOT NULL,
  `rule_name` VARCHAR(128) DEFAULT NULL,
  `domain_code` VARCHAR(32) DEFAULT NULL,
  `issue_type` VARCHAR(32) NOT NULL,
  `severity` VARCHAR(8) NOT NULL COMMENT 'P0/P1/P2/P3',
  `check_sql` TEXT NOT NULL COMMENT '只读检测SQL,返回受影响对象(禁止UPDATE/DELETE)',
  `count_sql` TEXT DEFAULT NULL COMMENT '统计受影响数量SQL',
  `evidence_sql` TEXT DEFAULT NULL COMMENT '取证据明细SQL(原始数据追踪)',
  `repair_route` VARCHAR(255) DEFAULT NULL COMMENT '修复入口路由',
  `enabled` TINYINT NOT NULL DEFAULT 0 COMMENT '1启用0停用(默认停用,人工确认后启用)',
  `remark` VARCHAR(512) DEFAULT NULL,
  `created_at` DATETIME DEFAULT NULL,
  `updated_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY `uk_rule_version` (`rule_code`, `rule_version`),
  KEY `idx_domain_type` (`domain_code`, `issue_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='数据质量检测规则(版本化)';

-- 6) 公式/指标字典种子：actual_formula 逐字来自代码(VERIFIED=已与代码核对)，expected 来自业务定义 ----
SET @f1=(SELECT COUNT(*) FROM db_amazon.t_dq_formula_dict WHERE metric_code='GROSS_PROFIT');
INSERT INTO db_amazon.t_dq_formula_dict
 (`metric_code`,`metric_name`,`domain_code`,`actual_formula`,`expected_formula`,`calc_version`,`verify_status`,`depends_fields`,`data_source`,`granularity`,`statistical_period`,`currency_unit`,`null_rule`,`zero_div_rule`,`remark`,`modifier`,`created_at`,`updated_at`)
SELECT 'GROSS_PROFIT','毛利润','PROFIT',
 'income(salesIncome+ salesAdjust + otherIncome) - (platformFee + refundFee + adFee + storageFee + purchaseCost + inboundCost + customFee); 任一必需成本项(ad/storage/purchase/inbound/custom)为NULL -> 毛利=NULL, NEEDS_DATA',
 '销售收入 + 销售调整收入 + 其他收入 - 平台交易费用 - 退款及退款相关费用 - 广告推广费用 - 仓储及服务费用 - 产品采购成本 - 头程物流费用 - 自定义费用',
 'v2.0.0-p0-needsdata','VERIFIED',
 'salesIncome,salesAdjust,otherIncome,platformFee,refundFee,adFee,storageFee,purchaseCost,inboundCost,customFee',
 'UniformProfitEngine -> t_profit_result_v2','SKU/ASIN/PARENT/MONTH','月/日','原币(不换算)',
 '收入项null按0(无该笔收入); 成本项null=未采集->毛利整体NULL',
 '不适用(毛利为减法无除法)',
 'actual_formula 来自 UniformProfitEngine.java 静态核对，非业务方签字确认；业务公式来自任务书，二者需业务复核一致',
 'system',NOW(),NOW()
WHERE @f1=0;

SET @f2=(SELECT COUNT(*) FROM db_amazon.t_dq_formula_dict WHERE metric_code='GROSS_MARGIN');
INSERT INTO db_amazon.t_dq_formula_dict
 (`metric_code`,`metric_name`,`domain_code`,`actual_formula`,`expected_formula`,`calc_version`,`verify_status`,`depends_fields`,`data_source`,`granularity`,`statistical_period`,`currency_unit`,`null_rule`,`zero_div_rule`,`remark`,`modifier`,`created_at`,`updated_at`)
SELECT 'GROSS_MARGIN','毛利率','PROFIT',
 'grossProfit * 100 / salesIncome, scale=8; salesIncome<=0 -> NULL (NOT_APPLICABLE)',
 '毛利润 / 销售收入 * 100%',
 'v2.0.0-p0-needsdata','VERIFIED',
 'grossProfit,salesIncome',
 'UniformProfitEngine -> t_profit_result_v2','SKU/ASIN/PARENT/MONTH','月/日','%',
 '毛利NULL或销售收入<=0 -> NULL, 展示 --',
 '销售收入=0 -> NULL(NOT_APPLICABLE), 禁止 Infinity/0%',
 '销售收入为零或缺失时必须显示不可计算',
 'system',NOW(),NOW()
WHERE @f2=0;

SET @f3=(SELECT COUNT(*) FROM db_amazon.t_dq_formula_dict WHERE metric_code='DEMAND_FORECAST_30D');
INSERT INTO db_amazon.t_dq_formula_dict
 (`metric_code`,`metric_name`,`domain_code`,`actual_formula`,`expected_formula`,`calc_version`,`verify_status`,`depends_fields`,`data_source`,`granularity`,`statistical_period`,`currency_unit`,`null_rule`,`zero_div_rule`,`remark`,`modifier`,`created_at`,`updated_at`)
SELECT 'DEMAND_FORECAST_30D','30天需求预测','FORECAST',
 'base=0.3*(sales7/7)+0.3*(sales15/15)+0.4*(salesMonth/30), *30; forecast30=base+ad; 低基数(月销<30)禁止放大; 无月销基准->NEEDS_DATA, forecast=NULL; forecast60/90沿用forecast30',
 '基于近7/15/30天销量加权预测30天需求，结合季节权重与广告，低基数不放大的需求',
 'v1.1.0-p1-forecast','VERIFIED',
 'sales7,sales15,salesMonth,targetWeight,ad',
 'DemandForecastEngine -> product_demand_forecasts','SKU/MARKETPLACE','滚动30天','件',
 '无有效月销量基准 -> NEEDS_DATA, forecast留NULL不补零',
 '分母30固定, 无除零风险',
 'forecast60/90 为v1.1.0冻结口径(沿用forecast30,不线性放大)',
 'system',NOW(),NOW()
WHERE @f3=0;

-- 7) 第一批检测规则种子（全部基于 P0-0 生产核实的真实表/字段，默认停用待人工确认后启用） ----
SET @r1=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='PRODUCT_KEY_MISSING' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (`rule_code`,`rule_version`,`rule_name`,`domain_code`,`issue_type`,`severity`,`check_sql`,`count_sql`,`evidence_sql`,`repair_route`,`enabled`,`remark`,`created_at`,`updated_at`)
SELECT 'PRODUCT_KEY_MISSING','v1.0','商品ASIN/SKU/站点关联完整性','PRODUCT','MISSING','P1',
 'SELECT sku AS object_id, asin AS asin, marketplaceid AS marketplace FROM db_amazon.t_product_info WHERE sku IS NULL OR sku = '''' OR asin IS NULL OR asin = '''' OR marketplaceid IS NULL OR marketplaceid = ''''',
 'SELECT COUNT(*) FROM db_amazon.t_product_info WHERE sku IS NULL OR sku = '''' OR asin IS NULL OR asin = '''' OR marketplaceid IS NULL OR marketplaceid = ''''',
 'SELECT id, sku, asin, marketplaceid, amazonAuthId, createdate FROM db_amazon.t_product_info WHERE sku IS NULL OR sku = '''' OR asin IS NULL OR asin = '''' OR marketplaceid IS NULL OR marketplaceid = ''''',
 '/amazon/product/list',0,'商品主数据关键字段缺失; 站点显示按 国家-店铺名 规则',NOW(),NOW()
WHERE @r1=0;

SET @r2=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='PROFIT_COST_MISSING' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (`rule_code`,`rule_version`,`rule_name`,`domain_code`,`issue_type`,`severity`,`check_sql`,`count_sql`,`evidence_sql`,`repair_route`,`enabled`,`remark`,`created_at`,`updated_at`)
SELECT 'PROFIT_COST_MISSING','v1.0','采购成本缺失导致毛利不完整','PROFIT','MISSING','P0',
 'SELECT sku AS object_id, marketplace AS marketplace, purchase_cost AS current_value FROM db_amazon.t_profit_result_v2 WHERE purchase_cost IS NULL',
 'SELECT COUNT(*) FROM db_amazon.t_profit_result_v2 WHERE purchase_cost IS NULL',
 'SELECT sku, marketplace, period, sales_income, purchase_cost, inbound_cost, ad_fee, gross_profit, gross_margin, data_completeness, missing_items, calc_version FROM db_amazon.t_profit_result_v2 WHERE purchase_cost IS NULL',
 '/amazon/profit/profitCenter',0,'P0-0已证实样本 purchase_cost=NULL -> gross_profit=NULL(NEEDS_DATA); 依赖完整利润的Agent决策应BLOCKED',NOW(),NOW()
WHERE @r2=0;

SET @r3=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='SEASON_WEIGHT_RANGE' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (`rule_code`,`rule_version`,`rule_name`,`domain_code`,`issue_type`,`severity`,`check_sql`,`count_sql`,`evidence_sql`,`repair_route`,`enabled`,`remark`,`created_at`,`updated_at`)
SELECT 'SEASON_WEIGHT_RANGE','v1.0','季节权重越界(10-100)','FORECAST','OUT_OF_RANGE','P2',
 'SELECT sku AS object_id, marketplaceid AS marketplace FROM db_amazon.product_seasonality_weights WHERE w1<10 OR w1>100 OR w2<10 OR w2>100 OR w3<10 OR w3>100 OR w4<10 OR w4>100 OR w5<10 OR w5>100 OR w6<10 OR w6>100 OR w7<10 OR w7>100 OR w8<10 OR w8>100 OR w9<10 OR w9>100 OR w10<10 OR w10>100 OR w11<10 OR w11>100 OR w12<10 OR w12>100',
 'SELECT COUNT(*) FROM db_amazon.product_seasonality_weights WHERE w1<10 OR w1>100 OR w12<10 OR w12>100',
 'SELECT * FROM db_amazon.product_seasonality_weights WHERE w1<10 OR w1>100 OR w12<10 OR w12>100',
 '/amazon/profit/seasonality',0,'12个月权重必须10-100; 列名以生产表为准(P0-0核实 product_seasonality_weights)',NOW(),NOW()
WHERE @r3=0;

SET @r4=(SELECT COUNT(*) FROM db_amazon.t_dq_rule WHERE rule_code='AD_REPORT_STALE' AND rule_version='v1.0');
INSERT INTO db_amazon.t_dq_rule
 (`rule_code`,`rule_version`,`rule_name`,`domain_code`,`issue_type`,`severity`,`check_sql`,`count_sql`,`evidence_sql`,`repair_route`,`enabled`,`remark`,`created_at`,`updated_at`)
SELECT 'AD_REPORT_STALE','v1.0','广告报表过期','ADV','STALE','P1',
 'SELECT '''' AS object_id, marketplaceid AS marketplace, MAX(bydate) AS current_value FROM db_amazon_adv.t_amz_advert_report GROUP BY marketplaceid HAVING MAX(bydate) < DATE_SUB(CURDATE(), INTERVAL 3 DAY)',
 'SELECT COUNT(DISTINCT marketplaceid) FROM db_amazon_adv.t_amz_advert_report WHERE bydate < DATE_SUB(CURDATE(), INTERVAL 3 DAY)',
 'SELECT marketplaceid, MAX(bydate) latest_bydate, COUNT(*) cnt FROM db_amazon_adv.t_amz_advert_report GROUP BY marketplaceid',
 '/amazon/adv/advertReport',0,'广告报表最新日期落后3天以上判过期; 列名 bydate 已按生产核实; 注意流量结算延迟72h',NOW(),NOW()
WHERE @r4=0;

SELECT '=== DHC P0-1 foundation applied (idempotent) ===' AS result;
