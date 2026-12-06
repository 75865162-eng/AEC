-- --------------------------------------------------------
-- 补货操作日志：关键操作(加入计划/调整数量/改渠道/对接采购/取消)留痕
-- --------------------------------------------------------

CREATE TABLE IF NOT EXISTS `t_replenish_opt_log` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `shopid` bigint unsigned NOT NULL COMMENT '店铺(公司)ID',
  `biz_type` varchar(30) NOT NULL COMMENT '业务类型：rule/calc/plan/adjust/purchase/cancel',
  `biz_id` bigint DEFAULT NULL COMMENT '业务对象ID',
  `msku` varchar(64) DEFAULT NULL COMMENT '本地SKU',
  `action` varchar(100) DEFAULT NULL COMMENT '操作动作',
  `before_value` text COMMENT '变更前值',
  `after_value` text COMMENT '变更后值',
  `reason` varchar(500) DEFAULT NULL COMMENT '操作原因',
  `operator` bigint unsigned DEFAULT NULL COMMENT '操作人ID',
  `operator_name` varchar(100) DEFAULT NULL COMMENT '操作人名称',
  `opttime` datetime DEFAULT NULL COMMENT '操作时间',
  PRIMARY KEY (`id`),
  KEY `idx_shop_time` (`shopid`, `opttime`),
  KEY `idx_biz` (`biz_type`, `biz_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='补货操作日志';
