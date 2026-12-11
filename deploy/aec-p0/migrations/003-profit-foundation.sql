-- ============================================================
-- AEC P0 · 可信数据底座与统一利润引擎 DDL
-- 目标库：db_amazon
-- 幂等：CREATE TABLE IF NOT EXISTS，可重复执行
-- 边界（红线）：
--   1. 只增不改：不修改、不删除任何现有表
--      (t_product_in_profit / t_amz_settlement_summary_sku_month / t_profitcfg 等一律不动)
--   2. 新旧并存：新引擎结果写入 t_profit_result_v2，旧结果保留做对比
--   3. 可追溯：所有新表带 created_at/updated_at/source/version
--   4. 缺失不补零：金额字段允许 NULL，未采集的成本项保持 NULL 并由 data_completeness 标注
--   5. 字符集统一 utf8mb4（修复 planName 中文乱码）
-- 回滚：见文件末尾（仅在确认无数据且需回退时手工执行）
-- 依据：docs/profit-engine/DATABASE-MIGRATION-PLAN.md / PROFIT-FORMULA-SPEC.md
-- 日期：2026-12-11
-- ============================================================
USE `db_amazon`;

-- ------------------------------------------------------------
-- 2.1 标准化财务交易明细表（财务原始逐笔，防重复同步，未归属保留）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `t_profit_finance_txn` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `txn_uid`         VARCHAR(128) NOT NULL COMMENT '稳定唯一键: 原始交易ID+来源; 空ID时按 来源+订单ID+SKU+日期+金额+序号 生成哈希',
  `source`          VARCHAR(32)  NOT NULL COMMENT 'SPAPI_FINANCE / ADS / ERP_LOCAL / MANUAL',
  `raw_txn_id`      VARCHAR(128) DEFAULT NULL COMMENT '原始交易ID(可空)',
  `shop_id`         BIGINT UNSIGNED DEFAULT NULL COMMENT '店铺ID',
  `seller_account_id` BIGINT UNSIGNED DEFAULT NULL COMMENT '卖家账户ID(租户边界)',
  `groupid`         BIGINT UNSIGNED DEFAULT NULL COMMENT '店铺分组ID',
  `marketplace`     VARCHAR(16)  DEFAULT NULL COMMENT '站点',
  `currency`        CHAR(5)      DEFAULT NULL COMMENT '原始币种',
  `sku`             CHAR(40)     DEFAULT NULL COMMENT 'SKU(关联失败保留NULL)',
  `asin`            CHAR(15)     DEFAULT NULL COMMENT 'ASIN',
  `parentasin`      CHAR(15)     DEFAULT NULL COMMENT '父ASIN',
  `order_id`        VARCHAR(64)  DEFAULT NULL COMMENT '订单ID',
  `txn_time`        DATETIME     DEFAULT NULL COMMENT '交易发生时间',
  `settlement_time` DATETIME     DEFAULT NULL COMMENT '结算时间(区分发生期与结算期)',
  `raw_amount`      DECIMAL(20,8) DEFAULT NULL COMMENT '原始金额(保留原始符号)',
  `std_amount`      DECIMAL(20,8) DEFAULT NULL COMMENT '标准化金额(换算到目标币种)',
  `fx_rate`         DECIMAL(20,10) DEFAULT NULL COMMENT '汇率',
  `fx_date`         DATE         DEFAULT NULL COMMENT '汇率日期',
  `subject`         VARCHAR(64)  DEFAULT NULL COMMENT '财务科目(见 PROFIT-FORMULA-SPEC 科目映射)',
  `include_in_profit` TINYINT(1) DEFAULT 1 COMMENT '是否纳入利润 1/0',
  `exclude_reason`  VARCHAR(255) DEFAULT NULL COMMENT '不纳入原因',
  `rule_version`    VARCHAR(32)  DEFAULT NULL COMMENT '归类规则版本',
  `unallocated`     TINYINT(1)   DEFAULT 0 COMMENT '无法归属SKU时保留=1, 不丢弃',
  `created_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `updated_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_uid_source` (`txn_uid`, `source`),
  KEY `idx_sku_time` (`sku`, `txn_time`),
  KEY `idx_subject` (`subject`),
  KEY `idx_order` (`order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P0统一利润底座-标准化财务交易明细';

-- ------------------------------------------------------------
-- 2.2 采购成本历史版本（历史月必须用当时成本，禁止当前价覆盖）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `t_profit_cost_history` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `sku`           CHAR(40)     NOT NULL COMMENT 'SKU',
  `effective_month` DATE       NOT NULL COMMENT '生效月份(历史月用当时成本)',
  `cost_amount`   DECIMAL(20,8) DEFAULT NULL COMMENT '成本金额(允许NULL=缺失,不补零)',
  `currency`      CHAR(5)      DEFAULT NULL,
  `version`       INT          NOT NULL DEFAULT 1 COMMENT '版本号',
  `source`        VARCHAR(64)  DEFAULT NULL COMMENT '来源: ERP采购单历史/手工',
  `created_at`    DATETIME     DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sku_month_ver` (`sku`, `effective_month`, `version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P0统一利润底座-采购成本历史版本';

-- ------------------------------------------------------------
-- 2.3 头程分摊（按发货批次关联SKU，分摊依据可追溯）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `t_profit_inbound_alloc` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `shipment_no`    VARCHAR(64)  DEFAULT NULL COMMENT '发货批次号',
  `sku`            CHAR(40)     DEFAULT NULL,
  `qty`            DECIMAL(20,4) DEFAULT NULL,
  `weight`         DECIMAL(20,4) DEFAULT NULL,
  `volume`         DECIMAL(20,4) DEFAULT NULL,
  `allocate_basis` VARCHAR(32)  DEFAULT NULL COMMENT '分摊依据 QTY/WEIGHT/VOLUME/MANUAL',
  `amount`         DECIMAL(20,8) DEFAULT NULL COMMENT '分摊金额(允许NULL=缺失)',
  `currency`       CHAR(5)      DEFAULT NULL,
  `source`         VARCHAR(64)  DEFAULT NULL,
  `created_at`     DATETIME     DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_shipment_sku` (`shipment_no`, `sku`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P0统一利润底座-头程物流分摊';

-- ------------------------------------------------------------
-- 2.4 历史汇率（按交易发生日换算，历史可重算）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `t_profit_fx_history` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `from_currency` CHAR(5) NOT NULL,
  `to_currency`   CHAR(5) NOT NULL,
  `fx_date`     DATE     NOT NULL COMMENT '汇率日期',
  `fx_rate`     DECIMAL(20,10) DEFAULT NULL COMMENT '汇率(允许NULL=缺失)',
  `source`      VARCHAR(64) DEFAULT NULL,
  `created_at`  DATETIME DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pair_date` (`from_currency`, `to_currency`, `fx_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P0统一利润底座-历史汇率';

-- ------------------------------------------------------------
-- 3 统一利润结果表（新引擎输出，与旧并存；毛利润+毛利率一次产出）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `t_profit_result_v2` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `scope_type`      VARCHAR(16)  NOT NULL COMMENT 'SKU/ASIN/PARENT/DAY/MONTH',
  `sku`             CHAR(40)     DEFAULT NULL,
  `asin`            CHAR(15)     DEFAULT NULL,
  `parentasin`      CHAR(15)     DEFAULT NULL,
  `shop_id`         BIGINT UNSIGNED DEFAULT NULL,
  `seller_account_id` BIGINT UNSIGNED DEFAULT NULL COMMENT '租户边界',
  `groupid`         BIGINT UNSIGNED DEFAULT NULL,
  `marketplace`     VARCHAR(16)  DEFAULT NULL,
  `period`          DATE         DEFAULT NULL COMMENT '统计周期(月/日)',
  `currency`        CHAR(5)      DEFAULT NULL,

  -- 收入项
  `sales_income`    DECIMAL(20,8) DEFAULT NULL COMMENT '销售收入(principal)',
  `sales_adjust`    DECIMAL(20,8) DEFAULT NULL COMMENT '销售调整收入(shipping+promotion,按原始符号)',
  `other_income`    DECIMAL(20,8) DEFAULT NULL COMMENT '其他收入(含FBA赔偿reimbursement)',
  -- 扣减项
  `platform_fee`    DECIMAL(20,8) DEFAULT NULL COMMENT '平台交易费(commission)',
  `refund_fee`      DECIMAL(20,8) DEFAULT NULL COMMENT '退款及相关(refund)',
  `ad_fee`          DECIMAL(20,8) DEFAULT NULL COMMENT '广告推广费(share_adv_spend_fee, NULL=未采集)',
  `storage_fee`     DECIMAL(20,8) DEFAULT NULL COMMENT '仓储及服务费(share_storage+fbafee等, NULL=未采集)',
  `purchase_cost`   DECIMAL(20,8) DEFAULT NULL COMMENT '产品采购成本(local_fifo_cost, NULL=未采集)',
  `inbound_cost`    DECIMAL(20,8) DEFAULT NULL COMMENT '头程物流费(NULL=未采集)',
  `custom_fee`      DECIMAL(20,8) DEFAULT NULL COMMENT '自定义费用(fin_sum_fee等)',

  -- 一次计算同时产出（自洽）
  `gross_profit`    DECIMAL(20,8) DEFAULT NULL COMMENT '毛利润(收入-各成本; 任一成本缺失则该值为估算,见completeness)',
  `gross_margin`    DECIMAL(20,8) DEFAULT NULL COMMENT '毛利率=毛利润/销售收入*100; 收入=0时为NULL(展示--)',

  -- 可追溯与质量
  `data_completeness` DECIMAL(5,2) DEFAULT NULL COMMENT '数据完整率0-100(成本项采集覆盖)',
  `missing_items`   VARCHAR(255) DEFAULT NULL COMMENT '缺失成本项清单(如 缺采购成本;缺头程)',
  `calc_version`    VARCHAR(64)  DEFAULT NULL COMMENT '计算引擎版本',
  `raw_data_version` VARCHAR(64) DEFAULT NULL COMMENT '原始数据版本/数据截止',
  `cost_version`    VARCHAR(64) DEFAULT NULL COMMENT '成本版本',
  `calc_time`       DATETIME     DEFAULT NULL COMMENT '计算时间',
  `calc_scope`      VARCHAR(255) DEFAULT NULL COMMENT '使用的数据范围',
  `recalc_reason`   VARCHAR(255) DEFAULT NULL COMMENT '重算原因',
  `created_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `updated_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_scope_period_ver` (`scope_type`, `sku`, `marketplace`, `period`, `calc_version`),
  KEY `idx_scope_period` (`scope_type`, `sku`, `period`),
  KEY `idx_version` (`calc_version`),
  KEY `idx_tenant` (`seller_account_id`, `marketplace`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P0统一利润引擎结果-毛利润毛利率同源';

-- ------------------------------------------------------------
-- 4 配置补齐 —— A1(2026-12-11)生产只读 DESCRIBE 核查结论：无需任何写操作
-- ------------------------------------------------------------
-- A1 实证（生产 db_amazon，只读）：
--   * t_profitcfg 实际已有 1 行: id=26138972982277800, name='系统默认利润计算方案',
--     sales_channel=amz_fba, sellerPlan=profession, shipmentStyle=manually,
--     字符集 utf8mb4_bin（数据正常，无中文乱码）。=> 不再插默认方案。
--   * t_profitcfgcountry 共 17 行, 外键列名是 `profitid`(非 cfgid),
--     且 17 行 profitid 全部 = 26138972982277800，正常关联，无孤儿。=> 无需 UPDATE。
--     (修正原审计文档"t_profitcfg=0 / 17 行孤儿"的过时/错误结论)
--   * t_amz_fin_settlement_formula 为空(0 行), 结算公式内容口径待用户确认(R2)。
--     => 本次不写，避免猜字段/猜口径。
-- 结论：配置侧现状已齐全，P0 阶段不动任何现有配置表。
-- (保留字段清单备查)
--   t_profitcfg 列: id,shop_id,isSystem,name,sales_channel,sellerPlan,shipmentStyle,
--     isDefault,opttime,createtime,operator,creator,isdelete,oldid
--   t_profitcfgcountry 外键列: profitid -> t_profitcfg.id

-- ============================================================
-- 回滚脚本（确认无数据且需回退时，手工逐条执行；不影响任何旧表）
-- DROP TABLE IF EXISTS `t_profit_result_v2`;
-- DROP TABLE IF EXISTS `t_profit_fx_history`;
-- DROP TABLE IF EXISTS `t_profit_inbound_alloc`;
-- DROP TABLE IF EXISTS `t_profit_cost_history`;
-- DROP TABLE IF EXISTS `t_profit_finance_txn`;
-- 注意：配置补齐的 INSERT/UPDATE 需按备份手工还原，DROP 表无法撤销配置改动。
-- ============================================================
