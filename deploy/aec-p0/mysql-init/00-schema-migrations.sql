-- 数据库迁移版本表：记录已执行的迁移脚本版本与校验和，避免无变化重复迁移。
-- 幂等：可重复执行。
-- 说明：docker-entrypoint-initdb.d 首次初始化时无默认库（本文件排在 01-init.sql 之前），
-- 故这里显式建库并用库名限定，避免 "ERROR 1046 No database selected"；
-- 其它业务库（如 db_ai）的版本表由 migrate.sh 按目标库幂等创建。
CREATE DATABASE IF NOT EXISTS `db_admin` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
CREATE TABLE IF NOT EXISTS `db_admin`.`schema_migrations` (
  version     VARCHAR(64)  NOT NULL COMMENT '迁移版本号（通常为文件名）',
  checksum    VARCHAR(64)  NOT NULL COMMENT '迁移文件 SHA256 校验和',
  applied_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '执行时间',
  PRIMARY KEY (version)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='数据库迁移版本记录';
