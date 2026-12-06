-- --------------------------------------------------------
-- 补货规则版本表：每次规则变更留痕，计算结果记录 version_id 保证可追溯
-- --------------------------------------------------------

CREATE TABLE IF NOT EXISTS `t_replenish_rule_version` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '版本号主键',
  `rule_id` bigint unsigned NOT NULL COMMENT '对应 t_replenish_rule.id',
  `shopid` bigint unsigned NOT NULL COMMENT '店铺(公司)ID',
  `snapshot` text COMMENT '规则快照(JSON：变更后的完整参数)',
  `change_type` varchar(20) DEFAULT NULL COMMENT '变更类型：create/update/delete',
  `change_reason` varchar(500) DEFAULT NULL COMMENT '变更原因',
  `operator` bigint unsigned DEFAULT NULL COMMENT '操作人',
  `opttime` datetime DEFAULT NULL COMMENT '操作时间',
  PRIMARY KEY (`id`),
  KEY `idx_rule` (`rule_id`, `opttime`),
  KEY `idx_shop` (`shopid`, `opttime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin COMMENT='补货规则历史版本';
