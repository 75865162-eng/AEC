-- --------------------------------------------------------
-- 补货计划明细：每个产品一行，记录建议量/调整量/渠道/时间与阶段数量
-- --------------------------------------------------------

CREATE TABLE IF NOT EXISTS `t_replenish_plan_item` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `plan_id` bigint unsigned NOT NULL COMMENT '补货计划ID',
  `result_id` bigint unsigned DEFAULT NULL COMMENT '来源补货建议ID',
  `shopid` bigint unsigned NOT NULL COMMENT '店铺(公司)ID',
  `msku` varchar(64) NOT NULL COMMENT '本地SKU',
  `asin` char(20) DEFAULT NULL COMMENT 'ASIN',
  `marketplaceid` char(15) DEFAULT NULL COMMENT '站点',
  `suggest_qty` int DEFAULT 0 COMMENT '系统建议数量',
  `plan_qty` int DEFAULT 0 COMMENT '运营调整后计划数量',
  `purchase_qty` int DEFAULT 0 COMMENT '实际采购数量',
  `shipped_qty` int DEFAULT 0 COMMENT '实际发货数量',
  `received_qty` int DEFAULT 0 COMMENT '实际入库数量',
  `route_type` tinyint DEFAULT NULL COMMENT '物流路径：1国内直发FBA 2海外仓中转',
  `channel` varchar(100) DEFAULT NULL COMMENT '补货物流渠道',
  `plan_ship_date` date DEFAULT NULL COMMENT '调整后预计发货时间',
  `plan_arrive_date` date DEFAULT NULL COMMENT '调整后预计到货时间',
  `adjust_reason` varchar(500) DEFAULT NULL COMMENT '调整原因',
  `status` varchar(30) DEFAULT NULL COMMENT '明细状态',
  `purchase_form_entry_id` bigint unsigned DEFAULT NULL COMMENT '关联ERP采购单明细ID',
  `createdate` datetime DEFAULT NULL COMMENT '创建时间',
  `opttime` datetime DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_plan` (`plan_id`),
  KEY `idx_result` (`result_id`),
  KEY `idx_msku` (`msku`, `marketplaceid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='补货计划明细';
