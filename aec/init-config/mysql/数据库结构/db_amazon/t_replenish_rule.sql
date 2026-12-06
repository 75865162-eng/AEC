-- --------------------------------------------------------
-- 补货规则表（优先级链 + 可配置参数）
-- 优先级：产品(sku+market) > 物流渠道(transtype) > 店铺站点(shopid+market) > 全局(shopid, sku为空)
-- 匹配时取 scope 最精确的一条；空字段表示该维度不限制。
-- 日销量规则复用现有 t_daysales_formula（按 shopid），本表只存补货周期/MOQ/覆盖天数等。
-- --------------------------------------------------------

CREATE TABLE IF NOT EXISTS `t_replenish_rule` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `shopid` bigint unsigned NOT NULL COMMENT '店铺(公司)ID',
  `scope` tinyint NOT NULL DEFAULT 0 COMMENT '规则级别：0全局 1店铺站点 2物流渠道 3产品；数值越大优先级越高',
  `msku` varchar(64) DEFAULT NULL COMMENT '本地SKU(scope=3时必填)',
  `marketplaceid` char(15) DEFAULT NULL COMMENT '站点(留空表示不限)',
  `transtype` bigint DEFAULT NULL COMMENT '物流渠道：1国内仓直发FBA 2国内仓->海外仓->FBA(scope=2时必填)',
  `purchase_days` int NOT NULL DEFAULT 3 COMMENT '采购计划+供应商备货交货(天)',
  `domestic_process_days` int NOT NULL DEFAULT 2 COMMENT '国内仓处理(天)',
  `first_leg_days` int NOT NULL DEFAULT 25 COMMENT '头程运输(天)：路径A为国内->FBA；路径B为国内->海外仓',
  `oversea_process_days` int NOT NULL DEFAULT 3 COMMENT '海外仓处理+海外仓->FBA(天)：仅路径B使用',
  `fba_receive_days` int NOT NULL DEFAULT 3 COMMENT 'FBA接收上架缓冲(天)',
  `safe_days` int NOT NULL DEFAULT 10 COMMENT '安全库存天数(独立于目标覆盖天数，不重复计入)',
  `target_cover_days` int NOT NULL DEFAULT 30 COMMENT '目标库存覆盖天数',
  `warn_days` int NOT NULL DEFAULT 15 COMMENT '断货预警天数：可售天数低于此值预警',
  `moq` int NOT NULL DEFAULT 1 COMMENT '供应商最小起订量MOQ',
  `pack_size` int NOT NULL DEFAULT 1 COMMENT '采购包装倍数(建议量按此倍数向上取整)',
  `enabled` bit(1) NOT NULL DEFAULT b'1' COMMENT '是否启用',
  `remark` varchar(500) DEFAULT NULL COMMENT '备注',
  `creator` bigint unsigned DEFAULT NULL COMMENT '创建人',
  `operator` bigint unsigned DEFAULT NULL COMMENT '操作人',
  `createdate` datetime DEFAULT NULL COMMENT '创建时间',
  `opttime` datetime DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_shop_scope` (`shopid`, `scope`, `enabled`),
  KEY `idx_msku_market` (`msku`, `marketplaceid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='补货规则(优先级链)';

-- 全局默认规则：shopid=0 兜底，所有字段有 DEFAULT，即使无匹配规则也能计算
INSERT IGNORE INTO `t_replenish_rule`
  (`shopid`, `scope`, `purchase_days`, `domestic_process_days`, `first_leg_days`,
   `fba_receive_days`, `safe_days`, `target_cover_days`, `warn_days`, `moq`, `pack_size`, `remark`)
VALUES
  (0, 0, 3, 2, 25, 3, 10, 30, 15, 1, 1, '系统默认规则(兜底)');
