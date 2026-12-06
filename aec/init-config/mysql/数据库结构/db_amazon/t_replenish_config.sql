-- --------------------------------------------------------
-- 补货建议全局配置表（全店统一默认参数，每个店铺一条）
-- 核心表格版：不做逐SKU配置弹窗，参数由此表统一管理
-- --------------------------------------------------------

CREATE TABLE IF NOT EXISTS `t_replenish_config` (
  `shopid` bigint unsigned NOT NULL COMMENT '店铺(公司)ID',
  `lead_time` int NOT NULL DEFAULT 30 COMMENT '头程时效(天)：采购下单到FBA可售的总周期',
  `safe_days` int NOT NULL DEFAULT 10 COMMENT '安全天数：额外缓冲天数',
  `warn_days` int NOT NULL DEFAULT 15 COMMENT '断货预警天数：可售天数低于此值预警',
  `updatetime` datetime DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`shopid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='补货建议全局配置';

-- 默认参数：头程30天 + 安全10天 = 备货周期40天；断货预警15天
-- shopid 需按生产环境实际店铺(公司)ID插入；此处用 0 作为兜底占位，SQL 以 ifnull 兜底默认值，不依赖本行
INSERT IGNORE INTO `t_replenish_config` (`shopid`, `lead_time`, `safe_days`, `warn_days`, `updatetime`)
VALUES (0, 30, 10, 15, NOW());
