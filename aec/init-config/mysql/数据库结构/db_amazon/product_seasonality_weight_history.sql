-- P1 淡旺季权重变化历史：只增不改，支撑审计与回滚。
-- 主事实源为 product_seasonality_weights；本表记录每次 import/人工保存/AI 提案的旧值与新值。
-- old_weights/new_weights 为 12 个月权重 JSON 数组（NULL 表示无变化/新增前无值），不补零、不臆造。
CREATE TABLE IF NOT EXISTS `product_seasonality_weight_history` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `seller_account_id` bigint unsigned DEFAULT NULL COMMENT '租户边界',
  `sku` varchar(64) NOT NULL COMMENT 'SKU(本地产品即ASIN)',
  `marketplaceid` char(15) DEFAULT NULL COMMENT '站点',
  `old_weights` varchar(255) DEFAULT NULL COMMENT '旧12月权重JSON数组,NULL=新增前无值',
  `new_weights` varchar(255) DEFAULT NULL COMMENT '新12月权重JSON数组',
  `old_source` varchar(20) DEFAULT NULL COMMENT '旧来源 MANUAL/SYSTEM/AGENT_PROPOSAL',
  `new_source` varchar(20) DEFAULT NULL COMMENT '新来源',
  `old_confidence` varchar(16) DEFAULT NULL,
  `new_confidence` varchar(16) DEFAULT NULL,
  `change_reason` varchar(255) DEFAULT NULL COMMENT '变化原因/AI推理摘要',
  `operator` bigint unsigned DEFAULT NULL COMMENT '操作人,AI提案可为NULL',
  `change_time` datetime DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_sku_time` (`sku`,`marketplaceid`,`change_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='P1淡旺季权重变化历史-只增,支撑审计与回滚';
