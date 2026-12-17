-- =====================================================================
-- 销售利润 · 手册口径事实层（2026-12-18）
-- 依据《销售利润-字段口径与聚合规则指导手册》§4.2 / §8：
--   DWD: fact_order_item / fact_fee_line
--   DWS: fact_order_asin_day / fact_metric_daily / fact_inventory_daily
--   维表: dim_fee_code / dim_marketplace_timezone
--   对账: fact_recon_result
-- 幂等：全部 CREATE TABLE IF NOT EXISTS；维表 INSERT IGNORE。
-- =====================================================================
USE db_amazon;

CREATE TABLE IF NOT EXISTS fact_order_item (
  id BIGINT NOT NULL AUTO_INCREMENT,
  source_row_id BIGINT NOT NULL COMMENT 't_orders_report.id 溯源',
  amazon_auth_id BIGINT NOT NULL,
  marketplace_id VARCHAR(32) NOT NULL DEFAULT '',
  shop_id BIGINT NULL,
  amazon_order_id VARCHAR(64) NOT NULL,
  sku VARCHAR(128) NOT NULL,
  asin VARCHAR(64) NULL,
  stat_date DATE NOT NULL COMMENT '下单日 order_date_local(订单报表 purchase_date 为站点本地时间)',
  purchase_time DATETIME NULL,
  order_status VARCHAR(32) NULL,
  is_canceled TINYINT NOT NULL DEFAULT 0,
  is_removed TINYINT NOT NULL DEFAULT 0,
  is_multichannel TINYINT NOT NULL DEFAULT 0,
  is_pending TINYINT NOT NULL DEFAULT 0,
  quantity DECIMAL(18,4) DEFAULT 0,
  item_price DECIMAL(18,4) DEFAULT 0,
  item_tax DECIMAL(18,4) DEFAULT 0,
  shipping_price DECIMAL(18,4) DEFAULT 0,
  shipping_tax DECIMAL(18,4) DEFAULT 0,
  gift_wrap_price DECIMAL(18,4) DEFAULT 0,
  gift_wrap_tax DECIMAL(18,4) DEFAULT 0,
  item_promotion_discount DECIMAL(18,4) DEFAULT 0,
  ship_promotion_discount DECIMAL(18,4) DEFAULT 0,
  currency VARCHAR(8) NULL,
  calc_version VARCHAR(40) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_source_row (source_row_id),
  KEY idx_stat (stat_date, amazon_auth_id, marketplace_id, sku),
  KEY idx_order (amazon_order_id, sku),
  KEY idx_sku (sku, stat_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='订单行事实(下单口径)';

CREATE TABLE IF NOT EXISTS fact_fee_line (
  id BIGINT NOT NULL AUTO_INCREMENT,
  source_type VARCHAR(16) NOT NULL COMMENT 'SETTLEMENT/ADS/STORAGE_ALLOC/COST',
  source_id VARCHAR(128) NOT NULL COMMENT '结算行id / 广告adId+bydate / 成本 key',
  fee_code VARCHAR(64) NOT NULL COMMENT 'dim_fee_code.fee_code',
  amount DECIMAL(18,4) NOT NULL COMMENT '费用本身为负,收入为正',
  stat_date DATE NOT NULL COMMENT '归属日(下单日/退款日/广告日/摊销日)',
  fee_date DATE NULL COMMENT '原始发生日(结算 posted_date / 广告 bydate)',
  order_stat_date DATE NULL COMMENT '原下单日(退款双口径/费用回挂)',
  amazon_auth_id BIGINT NOT NULL,
  marketplace_id VARCHAR(32) NOT NULL DEFAULT '',
  shop_id BIGINT NULL,
  sku VARCHAR(128) NULL,
  asin VARCHAR(64) NULL,
  amazon_order_id VARCHAR(64) NULL,
  currency VARCHAR(8) NULL,
  attribution_level VARCHAR(8) NOT NULL DEFAULT 'G0' COMMENT 'G0/G1/G2/G3',
  alloc_method VARCHAR(16) NULL COMMENT 'NONE/M1/M2/M3/M4/M5/M1xM2',
  alloc_base VARCHAR(200) NULL,
  alloc_group_id VARCHAR(64) NULL,
  calc_version VARCHAR(40) NULL,
  PRIMARY KEY (id),
  KEY idx_stat_sku (stat_date, amazon_auth_id, marketplace_id, sku),
  KEY idx_fee (fee_code, stat_date),
  KEY idx_source (source_type, source_id),
  KEY idx_fee_date (fee_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='费用行事实(G0直落/G1G2分摊/G3店铺级)';

CREATE TABLE IF NOT EXISTS fact_order_asin_day (
  stat_date DATE NOT NULL,
  amazon_auth_id BIGINT NOT NULL,
  marketplace_id VARCHAR(32) NOT NULL,
  sku VARCHAR(128) NOT NULL,
  asin VARCHAR(64) NULL,
  order_num INT NOT NULL DEFAULT 0 COMMENT 'COUNT(DISTINCT order_id) 桥表',
  sale_num DECIMAL(18,4) NOT NULL DEFAULT 0,
  sale_amount DECIMAL(18,4) NOT NULL DEFAULT 0,
  refund_num DECIMAL(18,4) NOT NULL DEFAULT 0,
  PRIMARY KEY (stat_date, amazon_auth_id, marketplace_id, sku),
  KEY idx_sku (sku, stat_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='日xASIN 订单量/销量/退款量';

CREATE TABLE IF NOT EXISTS fact_metric_daily (
  stat_date DATE NOT NULL,
  amazon_auth_id BIGINT NOT NULL,
  marketplace_id VARCHAR(32) NOT NULL,
  sku VARCHAR(128) NOT NULL,
  metric VARCHAR(64) NOT NULL,
  value DECIMAL(18,4) NULL,
  source_layer VARCHAR(16) NULL COMMENT 'EST/ACTUAL/SETTLED',
  updated_at DATETIME NULL,
  PRIMARY KEY (stat_date, amazon_auth_id, marketplace_id, sku, metric),
  KEY idx_metric (metric, stat_date),
  KEY idx_sku (sku, stat_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='日xASIN 指标(每字段存分子,不存比率)';

CREATE TABLE IF NOT EXISTS fact_inventory_daily (
  stat_date DATE NOT NULL,
  amazon_auth_id BIGINT NOT NULL,
  marketplace_id VARCHAR(32) NOT NULL,
  sku VARCHAR(128) NOT NULL,
  asin VARCHAR(64) NULL,
  fba_fulfillable INT NULL,
  fba_reserved INT NULL,
  fba_inbound INT NULL,
  PRIMARY KEY (stat_date, amazon_auth_id, marketplace_id, sku)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='日库存快照(区间末日取值)';

CREATE TABLE IF NOT EXISTS dim_fee_code (
  fee_code VARCHAR(64) NOT NULL,
  fee_name VARCHAR(128) NOT NULL,
  transaction_type VARCHAR(32) NOT NULL DEFAULT '*',
  amount_type VARCHAR(64) NOT NULL DEFAULT '*',
  amount_description VARCHAR(128) NOT NULL DEFAULT '*',
  group_name VARCHAR(32) NULL,
  formula_field VARCHAR(64) NULL COMMENT '28项公式字段;NULL=不入公式',
  in_profit TINYINT NOT NULL DEFAULT 1,
  attribution_level VARCHAR(8) NOT NULL DEFAULT 'G0',
  sort_order INT DEFAULT 0,
  PRIMARY KEY (fee_code, transaction_type, amount_type, amount_description),
  KEY idx_map (amount_type, amount_description),
  KEY idx_tx (transaction_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='结算金额描述白名单(fee_code 字典)';

CREATE TABLE IF NOT EXISTS dim_marketplace_timezone (
  marketplace_id VARCHAR(32) NOT NULL,
  country_code VARCHAR(8) NULL,
  marketplace_name VARCHAR(64) NULL,
  tz_name VARCHAR(64) NULL,
  utc_offset_minutes INT DEFAULT 0,
  note VARCHAR(200) NULL,
  PRIMARY KEY (marketplace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站点时区表';

CREATE TABLE IF NOT EXISTS fact_recon_result (
  batch_date DATE NOT NULL,
  begin_date DATE NOT NULL,
  end_date DATE NOT NULL,
  check_code VARCHAR(8) NOT NULL,
  check_name VARCHAR(120) NOT NULL,
  status VARCHAR(8) NOT NULL COMMENT 'PASS/FAIL/SKIP',
  metric1 DECIMAL(20,4) NULL,
  metric2 DECIMAL(20,4) NULL,
  detail VARCHAR(500) NULL,
  checked_at DATETIME NULL,
  PRIMARY KEY (batch_date, begin_date, end_date, check_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='对账12条结果';
