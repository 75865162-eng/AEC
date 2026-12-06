-- --------------------------------------------------------
-- 补货计划主表：补货建议经运营确认后形成计划，可对接现有ERP采购单
-- 区分：系统建议量 / 运营调整后计划量 / 实际采购量 / 实际发货量 / 实际入库量
-- --------------------------------------------------------

CREATE TABLE IF NOT EXISTS `t_replenish_plan` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `plan_no` varchar(50) NOT NULL COMMENT '补货计划单号',
  `shopid` bigint unsigned NOT NULL COMMENT '店铺(公司)ID',
  `status` varchar(30) NOT NULL DEFAULT '待处理' COMMENT '状态：待处理/已加入计划/待采购/采购中/待发货/运输中/部分到货/已完成/已取消',
  `result_id` bigint unsigned DEFAULT NULL COMMENT '来源补货建议ID(t_replenish_result.id)，批量计划为null',
  `route_type` tinyint DEFAULT NULL COMMENT '物流路径：1国内直发FBA 2海外仓中转',
  `purchase_form_id` bigint unsigned DEFAULT NULL COMMENT '关联的ERP采购单ID(t_erp_purchase_form.id)',
  `total_suggest_qty` int DEFAULT 0 COMMENT '系统建议总数量',
  `total_plan_qty` int DEFAULT 0 COMMENT '运营调整后计划总数量',
  `total_purchase_qty` int DEFAULT 0 COMMENT '实际采购数量',
  `total_shipped_qty` int DEFAULT 0 COMMENT '实际发货数量',
  `total_received_qty` int DEFAULT 0 COMMENT '实际入库数量',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注/调整原因',
  `creator` bigint unsigned DEFAULT NULL COMMENT '创建人(操作人)',
  `operator` bigint unsigned DEFAULT NULL COMMENT '操作人',
  `createdate` datetime DEFAULT NULL COMMENT '创建时间',
  `opttime` datetime DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_plan_no` (`plan_no`),
  KEY `idx_shop_status` (`shopid`, `status`),
  KEY `idx_purchase_form` (`purchase_form_id`),
  KEY `idx_result` (`result_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='补货计划主表';
