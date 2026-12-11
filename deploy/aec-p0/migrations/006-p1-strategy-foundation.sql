-- ============================================================
-- AEC P1 · 商品经营标签与库存健康度 数据底座
-- 目标库：db_amazon  |  日期：2026-12-11
-- 依据：P0-P4 规划文档第5章；复用 t_replenish_result / t_product_info
-- 红线：
--   1. 只增不改：不动 t_replenish_result / t_product_info 及任何现有表
--   2. 租户边界：seller_account_id + marketplace + sku 唯一三元组
--   3. 缺失不补零：无法判断的字段留 NULL / NEEDS_DATA
--   4. 风险优先分档：库存健康五档，严重积压为独立风险标记
--   5. 三来源标签：MANUAL / SYSTEM / AGENT_PROPOSAL，人工锁定不覆盖
--   6. 幂等 utf8mb4；末尾附回滚
-- ============================================================
USE `db_amazon`;

-- ------------------------------------------------------------
-- 6.1 库存健康度结果（复用补货结果，叠加五档风险优先分档）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `product_inventory_health` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `seller_account_id` BIGINT UNSIGNED DEFAULT NULL COMMENT '租户边界',
  `shopid`          BIGINT UNSIGNED DEFAULT NULL,
  `groupid`         BIGINT UNSIGNED DEFAULT NULL,
  `sku`             VARCHAR(64)  NOT NULL COMMENT 'SKU',
  `asin`            CHAR(20)     DEFAULT NULL,
  `marketplaceid`   CHAR(15)     DEFAULT NULL COMMENT '站点',

  -- 覆盖量 vs 供给量（分离，不混用）
  `fba_available`   INT          DEFAULT NULL COMMENT 'FBA可售',
  `inbound_confirmed` INT        DEFAULT NULL COMMENT '确认在途(fba_inbound_shipped+received)',
  `sales_month`     INT          DEFAULT NULL COMMENT '近30天月销量',
  `cover_days`      DECIMAL(12,1) DEFAULT NULL COMMENT 'FBA覆盖天数=可售/日均',
  `cover_months`    DECIMAL(10,2) DEFAULT NULL COMMENT '库存覆盖月数(当前FBA角度)',
  `supply_months`   DECIMAL(10,2) DEFAULT NULL COMMENT '库存供给月数(FBA+确认在途角度)',

  -- 风险分档（五档，风险优先；严重积压独立标记）
  `health_status`   VARCHAR(24)  DEFAULT NULL COMMENT '马上断货/库存不足/库存合适/库存冗余/严重积压/NEEDS_DATA',
  `risk_level`      INT          DEFAULT NULL COMMENT '风险优先级 1最高(马上断货)~5, NULL=未知',
  `overstock_flag`  TINYINT(1)   DEFAULT 0 COMMENT '严重积压独立风险标记(>5月)',
  `stockout_date`   DATE         DEFAULT NULL COMMENT '预计断货日',
  `arrive_date`     DATE         DEFAULT NULL COMMENT '补货到货日',
  `gap_days`        INT          DEFAULT NULL COMMENT '到货晚于断货的天数(>0=断货缺口)',

  -- 可追溯
  `data_enough`     TINYINT(1)   DEFAULT 0 COMMENT '数据是否足够判断(0=NEEDS_DATA不补零)',
  `source_cover_days` DECIMAL(12,1) DEFAULT NULL COMMENT '复用补货引擎cover_days原值',
  `source_status`   VARCHAR(30)  DEFAULT NULL COMMENT '补货引擎原stockout_status',
  `calc_version`    VARCHAR(64)  DEFAULT NULL,
  `calc_time`       DATETIME     DEFAULT NULL,
  `created_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `updated_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_sku_market` (`seller_account_id`, `sku`, `marketplaceid`),
  KEY `idx_status` (`health_status`),
  KEY `idx_risk` (`risk_level`),
  KEY `idx_stockout` (`stockout_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P1库存健康度-五档风险优先分档';

-- ------------------------------------------------------------
-- 6.2 商品经营标签（组合式，三来源，可锁定）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `product_strategy_tags` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `seller_account_id` BIGINT UNSIGNED DEFAULT NULL COMMENT '租户边界',
  `sku`             VARCHAR(64)  NOT NULL,
  `asin`            CHAR(20)     DEFAULT NULL,
  `marketplaceid`   CHAR(15)     DEFAULT NULL,
  `dimension`       CHAR(1)      NOT NULL COMMENT '维度 A生命周期/B库存健康/C经营策略/D季节/F经营目标',
  `tag_code`        VARCHAR(32)  NOT NULL COMMENT '标签代码',
  `tag_name`        VARCHAR(64)  DEFAULT NULL COMMENT '标签名称',
  `source`          VARCHAR(20)  NOT NULL COMMENT 'MANUAL/SYSTEM/AGENT_PROPOSAL',
  `locked`          TINYINT(1)   DEFAULT 0 COMMENT '人工锁定:系统自动更新不得覆盖',
  `effective_from`  DATE         DEFAULT NULL,
  `effective_to`    DATE         DEFAULT NULL COMMENT '人工标签有效期,到期提醒复核',
  `reason`          VARCHAR(255) DEFAULT NULL,
  `rule_version`    VARCHAR(64)  DEFAULT NULL,
  `calc_time`       DATETIME     DEFAULT NULL,
  `operator`        BIGINT UNSIGNED DEFAULT NULL COMMENT '设置人',
  `created_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP,
  `updated_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_sku_dim` (`seller_account_id`, `sku`, `marketplaceid`, `dimension`),
  KEY `idx_source` (`source`),
  KEY `idx_code` (`dimension`, `tag_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P1商品经营标签-组合式五维三来源';

-- ------------------------------------------------------------
-- 6.3 标签变化历史（只增不改，可回溯）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `product_strategy_history` (
  `id`              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  `seller_account_id` BIGINT UNSIGNED DEFAULT NULL,
  `sku`             VARCHAR(64)  NOT NULL,
  `marketplaceid`   CHAR(15)     DEFAULT NULL,
  `dimension`       CHAR(1)      NOT NULL,
  `old_code`        VARCHAR(32)  DEFAULT NULL COMMENT '原标签(空=新增)',
  `new_code`        VARCHAR(32)  DEFAULT NULL COMMENT '新标签',
  `change_reason`   VARCHAR(255) DEFAULT NULL COMMENT '变化原因',
  `source`          VARCHAR(20)  DEFAULT NULL,
  `operator`        BIGINT UNSIGNED DEFAULT NULL,
  `change_time`     DATETIME     DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_sku_dim_time` (`sku`, `dimension`, `change_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P1标签变化历史-只增不改';

-- ============================================================
-- 回滚（确认无数据且需回退时手工执行，不影响任何现有表）
-- DROP TABLE IF EXISTS `product_strategy_history`;
-- DROP TABLE IF EXISTS `product_strategy_tags`;
-- DROP TABLE IF EXISTS `product_inventory_health`;
-- ============================================================
