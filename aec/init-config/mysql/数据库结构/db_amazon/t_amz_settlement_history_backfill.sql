-- 历史结算流水回补（Finances API 财务事件）三张表：原始事件 staging、事件组对账、事件→结算明细映射
-- 来源：SettlementReport flat file 在 Reports API 仅保留 90 天，无法回拉近一年；Finances API 财务事件组保留两年。
CREATE TABLE IF NOT EXISTS `t_amz_settlement_history_event` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `amazon_auth_id` bigint unsigned NOT NULL,
  `group_id` varchar(64) DEFAULT NULL,
  `event_type` varchar(64) NOT NULL,
  `component` varchar(40) NOT NULL DEFAULT '',
  `ftype` varchar(100) NOT NULL DEFAULT '',
  `amount` decimal(20,6) DEFAULT NULL,
  `currency` varchar(8) DEFAULT NULL,
  `order_id` varchar(64) DEFAULT NULL,
  `order_item_id` varchar(64) DEFAULT NULL,
  `sku` varchar(100) DEFAULT NULL,
  `quantity` int DEFAULT NULL,
  `marketplace_name` varchar(40) DEFAULT NULL,
  `posted_at_utc` datetime DEFAULT NULL,
  `posted_at_local` datetime DEFAULT NULL,
  `posted_date` date DEFAULT NULL,
  `window_begin` date DEFAULT NULL,
  `create_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_posted_date` (`posted_date`),
  KEY `idx_order_sku` (`order_id`,`sku`),
  KEY `idx_type` (`event_type`,`component`,`ftype`),
  KEY `idx_auth_date` (`amazon_auth_id`,`posted_date`),
  KEY `idx_group` (`group_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='历史结算流水-财务事件原始行(staging)';

CREATE TABLE IF NOT EXISTS `t_amz_settlement_history_job` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `amazon_auth_id` bigint unsigned DEFAULT NULL,
  `begin_date` date NOT NULL,
  `end_date` date NOT NULL,
  `status` varchar(20) NOT NULL,
  `windows_done` int DEFAULT 0,
  `windows_total` int DEFAULT 0,
  `pages` bigint DEFAULT 0,
  `rows_written` bigint DEFAULT 0,
  `message` varchar(2000) DEFAULT NULL,
  `started_at` datetime DEFAULT NULL,
  `updated_at` datetime DEFAULT NULL,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='历史结算流水回补任务';

CREATE TABLE IF NOT EXISTS `t_amz_settlement_history_group` (
  `group_id` varchar(64) NOT NULL,
  `amazon_auth_id` bigint unsigned NOT NULL,
  `start_time` datetime DEFAULT NULL,
  `end_time` datetime DEFAULT NULL,
  `currency` varchar(8) DEFAULT NULL,
  `original_total` decimal(18,2) DEFAULT NULL,
  `converted_total` decimal(18,2) DEFAULT NULL,
  `processing_status` varchar(30) DEFAULT NULL,
  `fund_transfer_status` varchar(30) DEFAULT NULL,
  `fund_transfer_date` datetime DEFAULT NULL,
  `rows_loaded` int DEFAULT 0,
  `sum_loaded` decimal(18,2) DEFAULT NULL,
  `loaded` tinyint DEFAULT 0,
  `note` varchar(500) DEFAULT NULL,
  `updated_at` datetime DEFAULT NULL,
  PRIMARY KEY (`group_id`,`amazon_auth_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='历史结算流水-财务事件组与合计校验';

CREATE TABLE IF NOT EXISTS `t_amz_settlement_history_map` (
  `event_type` varchar(64) NOT NULL,
  `component` varchar(40) NOT NULL DEFAULT '',
  `ftype` varchar(100) NOT NULL DEFAULT '',
  `tx_type` varchar(40) NOT NULL,
  `amount_type` varchar(40) NOT NULL,
  `amount_description` varchar(100) NOT NULL,
  `note` varchar(200) DEFAULT NULL,
  PRIMARY KEY (`event_type`,`component`,`ftype`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='历史结算流水-(事件,分量,类型)->结算明细科目映射';
