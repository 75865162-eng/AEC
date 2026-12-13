-- DHC 首页补录闭环：补录审计留痕表（受控手动执行，不随自动部署注册）
-- ============================================================
-- 用途：
--   首页「依次补完缺失内容」的每一次补录都写一条审计：操作人、规则码、对象、前后值、时间。
--   仅记录补录动作本身；真实业务值写入各自的真实源表（不在此表存业务数据副本）。
-- 安全：
--   - 本表只记录补录动作，不改任何业务表；业务值写入由后端服务按字段白名单受控执行。
--   - 操作人来自登录会话，服务端强制写入，不接受前端传入的伪造操作人。
-- 为什么放 migrations/：受控变更，需人工核对后手动执行，不进 mysql-init 自动链路。
-- 幂等：CREATE TABLE IF NOT EXISTS；重复执行不报错。
-- 回滚：执行 rollback-015-dq-repair-log.sql。
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS db_amazon.t_dq_repair_log (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `issue_key` VARCHAR(64) NOT NULL COMMENT '关联 t_dq_issue.issue_key',
  `rule_code` VARCHAR(64) NOT NULL COMMENT '规则编码',
  `target_table` VARCHAR(128) NOT NULL COMMENT '真实写入目标表',
  `target_field` VARCHAR(128) DEFAULT NULL COMMENT '真实写入字段(多字段逗号分隔)',
  `object_type` VARCHAR(64) DEFAULT NULL COMMENT '对象类型',
  `object_id` VARCHAR(128) DEFAULT NULL COMMENT '对象标识(真实业务主键)',
  `marketplace` VARCHAR(32) DEFAULT NULL COMMENT '站点',
  `before_value` VARCHAR(1000) DEFAULT NULL COMMENT '补录前值(字符串保留原始精度); NULL=原本缺失',
  `after_value` VARCHAR(1000) DEFAULT NULL COMMENT '补录后值',
  `extra` VARCHAR(1000) DEFAULT NULL COMMENT '附加信息(JSON: 时间范围/成本版本/重算结果等)',
  `operator` VARCHAR(64) DEFAULT NULL COMMENT '操作人(服务端从会话强制写入)',
  `result` VARCHAR(16) NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS/FAILED',
  `error_message` VARCHAR(1000) DEFAULT NULL COMMENT '失败原因',
  `created_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_issue_key` (`issue_key`),
  KEY `idx_operator_time` (`operator`,`created_at`),
  KEY `idx_rule` (`rule_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='DHC补录审计留痕表';

SELECT '=== DHC repair-log migration applied (idempotent) ===' AS result;
