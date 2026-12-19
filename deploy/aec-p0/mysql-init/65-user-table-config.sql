-- 账号级表格列配置（显隐、顺序、宽度）。
-- 全限定 db_admin. 前缀：migrate.sh 也会对 db_ai 执行本目录，其他库幂等无害。
CREATE TABLE IF NOT EXISTS `db_admin`.`t_sys_user_table_config` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `userid` BIGINT NOT NULL COMMENT '账号ID',
  `table_key` VARCHAR(100) NOT NULL COMMENT '表格标识，如 localproduct',
  `config_json` LONGTEXT NOT NULL COMMENT '列布局JSON（key/visible/width）',
  `createtime` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `updatetime` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_user_table_config_user_table` (`userid`, `table_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='账号级表格列配置';
