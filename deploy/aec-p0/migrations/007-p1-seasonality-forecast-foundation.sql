-- ============================================================
-- AEC P1 补充 · 季节权重 / 需求预测 / 经营主档 / 库存快照 数据底座
-- 目标库：db_amazon  |  日期：2026-12-11
-- 依据：P0-P4 规划文档第5.2节；不复用 t_product_in_presale(生产为空表)
-- 红线：
--   1. 只增不改：不动任何现有表
--   2. 租户边界：seller_account_id + marketplace + sku/asin 唯一
--      注意：唯一键不含 seller_account_id（补货结果该字段为 NULL，
--            MySQL 唯一键中 NULL 不相等会导致 upsert 失效，历史教训）
--   3. 缺失不补零：无法判断的字段留 NULL / NEEDS_DATA，绝不写 0 冒充
--   4. 权重/预测/置信度均带版本，可追溯；权重变更不直接动作
--   5. 幂等 utf8mb4；末尾附回滚
-- ============================================================
USE `db_amazon`;

-- ------------------------------------------------------------
-- 7.1 12月季节权重（每 ASIN 独立；父级继承、子级覆盖；带版本）
--     weights w1~w12 取值 10~100；NULL=该月无权重(NEEDS_DATA)
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `product_seasonality_weights` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `seller_account_id` BIGINT UNSIGNED DEFAULT NULL COMMENT '租户边界',
  `sku`             VARCHAR(64)  NOT NULL COMMENT 'SKU',
  `asin`            CHAR(20)     DEFAULT NULL COMMENT 'ASIN',
  `marketplaceid`   CHAR(15)     DEFAULT NULL COMMENT '站点',
  `w1`  SMALLINT DEFAULT NULL, `w2`  SMALLINT DEFAULT NULL, `w3`  SMALLINT DEFAULT NULL,
  `w4`  SMALLINT DEFAULT NULL, `w5`  SMALLINT DEFAULT NULL, `w6`  SMALLINT DEFAULT NULL,
  `w7`  SMALLINT DEFAULT NULL, `w8`  SMALLINT DEFAULT NULL, `w9`  SMALLINT DEFAULT NULL,
  `w10` SMALLINT DEFAULT NULL, `w11` SMALLINT DEFAULT NULL, `w12` SMALLINT DEFAULT NULL,
  `inherit_from`    VARCHAR(64)  DEFAULT NULL COMMENT '父级SKU(父级继承标记)',
  `is_parent`       TINYINT(1)   DEFAULT 0 COMMENT '是否父级权重源',
  `source`          VARCHAR(20)  DEFAULT 'SYSTEM' COMMENT 'MANUAL/SYSTEM/AGENT_PROPOSAL',
  `version`         VARCHAR(32)  DEFAULT NULL COMMENT '规则版本',
  `confidence`      VARCHAR(16)  DEFAULT NULL COMMENT 'HIGH/MEDIUM/LOW',
  `reason`          VARCHAR(255) DEFAULT NULL,
  `calc_time`       DATETIME     DEFAULT NULL,
  `created_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `updated_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sku_market` (`sku`, `marketplaceid`),
  KEY `idx_asin` (`asin`),
  KEY `idx_inherit` (`inherit_from`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P1季节权重-12月权重10~100/父子继承/版本';

-- ------------------------------------------------------------
-- 7.2 需求预测（多窗口 + 两模式 + 置信度三级 + 低基数保护）
--     forecast_30/60/90 为未来窗口预测销量；NULL=NEEDS_DATA不补零
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `product_demand_forecasts` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `seller_account_id` BIGINT UNSIGNED DEFAULT NULL COMMENT '租户边界',
  `sku`             VARCHAR(64)  NOT NULL,
  `asin`            CHAR(20)     DEFAULT NULL,
  `marketplaceid`   CHAR(15)     DEFAULT NULL,
  -- 多窗口输入（复用补货销量窗口）
  `sales_today`     INT          DEFAULT NULL COMMENT '近1天销量(NULL=源无数据)',
  `sales_seven`     INT          DEFAULT NULL COMMENT '近7天销量',
  `sales_fifteen`   INT          DEFAULT NULL COMMENT '近15天销量',
  `sales_month`     INT          DEFAULT NULL COMMENT '近30天销量(基准)',
  -- 预测输出（窗口）
  `forecast_30`     DECIMAL(12,2) DEFAULT NULL COMMENT '未来30天预测(NULLED=NEEDS_DATA)',
  `forecast_60`     DECIMAL(12,2) DEFAULT NULL COMMENT '未来60天预测',
  `forecast_90`     DECIMAL(12,2) DEFAULT NULL COMMENT '未来90天预测',
  -- 自然/广告增量分离：总需求=自然预测+广告增量，不重复计广告归因
  `natural_forecast`  DECIMAL(12,2) DEFAULT NULL COMMENT '自然需求预测(不含广告归因)',
  `ad_incremental`    DECIMAL(12,2) DEFAULT NULL COMMENT '广告增量预测',
  -- 模式与置信度
  `mode`            VARCHAR(24)  DEFAULT NULL COMMENT 'BASE_MONTH基准月对比 / YEAR_NORMALIZED全年标准化',
  `confidence`      VARCHAR(16)  DEFAULT NULL COMMENT 'HIGH/MEDIUM/LOW',
  `low_base_risk`   TINYINT(1)   DEFAULT 0 COMMENT '低基数风险标记(断货/广告关闭/新品)：须人工确认不放大',
  `trend`           VARCHAR(16)  DEFAULT NULL COMMENT 'UP/FLAT/DOWN',
  `base_weight`     DECIMAL(6,2) DEFAULT NULL COMMENT '基准月权重(模式一分母)',
  `target_weight`   DECIMAL(6,2) DEFAULT NULL COMMENT '目标月权重',
  `formula_version` VARCHAR(64)  DEFAULT NULL COMMENT '公式版本',
  `data_enough`     TINYINT(1)   DEFAULT 0 COMMENT '数据是否充分',
  -- 历史同窗口(去年目标月+后2月)销量：置信度诊断展示 + 降级判定(不参与预测公式)
  `hist_ref_months` VARCHAR(32)  DEFAULT NULL COMMENT '去年同窗口参考月份,如 11,12,1',
  `hist_month_qty`  VARCHAR(256) DEFAULT NULL COMMENT '去年同窗口三月销量JSON,如 {"11":120,"12":95,"1":88}',
  `hist_data_status` VARCHAR(32) DEFAULT 'NO_HISTORY' COMMENT '历史数据质量:VALID/PARTIAL_HISTORY/NO_HISTORY',
  `hist_complete`   TINYINT(1)   DEFAULT 0 COMMENT '去年同窗口三月是否齐全(缺任一月=0)→置信度最多MEDIUM',
  `reason`          VARCHAR(255) DEFAULT NULL,
  `calc_time`       DATETIME     DEFAULT NULL,
  `created_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `updated_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sku_market` (`sku`, `marketplaceid`),
  KEY `idx_confidence` (`confidence`),
  KEY `idx_low_base` (`low_base_risk`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P1需求预测-多窗口/两模式/置信度/低基数保护';

-- ------------------------------------------------------------
-- 7.3 经营策略主档（owner / goal / locked）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `product_strategy_profile` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `seller_account_id` BIGINT UNSIGNED DEFAULT NULL COMMENT '租户边界',
  `sku`             VARCHAR(64)  NOT NULL,
  `asin`            CHAR(20)     DEFAULT NULL,
  `marketplaceid`   CHAR(15)     DEFAULT NULL,
  `owner`           VARCHAR(64)  DEFAULT NULL COMMENT '负责人',
  `goal`            VARCHAR(32)  DEFAULT NULL COMMENT '经营目标 GROWTH/PROFIT/CLEARANCE/HOLD',
  `locked`          TINYINT(1)   DEFAULT 0 COMMENT '人工锁定:系统自动标签不可覆盖',
  `goal_min_profit` DECIMAL(12,2) DEFAULT NULL COMMENT '清库存最低可接受利润(负数允许亏损清仓)',
  `goal_deadline`   DATE         DEFAULT NULL COMMENT '清库存截止日期',
  `notes`           VARCHAR(500) DEFAULT NULL,
  `operator`        BIGINT UNSIGNED DEFAULT NULL,
  `created_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `updated_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sku_market` (`sku`, `marketplaceid`),
  KEY `idx_goal` (`goal`),
  KEY `idx_owner` (`owner`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P1经营策略主档-owner/goal/locked';

-- ------------------------------------------------------------
-- 7.4 库存历史快照（可追溯，只增不改）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `product_inventory_snapshots` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `seller_account_id` BIGINT UNSIGNED DEFAULT NULL COMMENT '租户边界',
  `sku`             VARCHAR(64)  NOT NULL,
  `marketplaceid`   CHAR(15)     DEFAULT NULL,
  `fba_available`   INT          DEFAULT NULL COMMENT 'FBA可售',
  `fba_inbound`     INT          DEFAULT NULL COMMENT 'FBA在途',
  `fba_reserved`    INT          DEFAULT NULL COMMENT 'FBA预留',
  `afn_warehouse`   INT          DEFAULT NULL COMMENT '运营中心库存',
  `api_source`      VARCHAR(32)  DEFAULT NULL COMMENT '快照来源 API/REPORT/MANUAL',
  `snapshot_time`   DATETIME     DEFAULT NULL COMMENT '快照时间',
  `created_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_sku_time` (`sku`, `marketplaceid`, `snapshot_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P1库存历史快照-只增可追溯';

-- ============================================================
-- 回滚（确认无数据且需回退时手工执行，不影响任何现有表）
-- DROP TABLE IF EXISTS `product_inventory_snapshots`;
-- DROP TABLE IF EXISTS `product_strategy_profile`;
-- DROP TABLE IF EXISTS `product_demand_forecasts`;
-- DROP TABLE IF EXISTS `product_seasonality_weights`;
-- ============================================================
