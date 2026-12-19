-- MCP 调用方 API Key 表：页面「MCP 服务配置 → 调用方 Token」生成/吊销。
-- 库：db_ai；仅存明文 token 的 SHA-256 与展示前缀，不回传明文（仅创建时返回一次）。
-- 全限定 db_ai. 前缀：migrate.sh 会对 db_admin 与 db_ai 都执行本目录脚本，
-- 全限定确保在对 db_admin 执行时也只操作 db_ai 且幂等成功。
-- 幂等：CREATE TABLE IF NOT EXISTS，可重复执行。
CREATE TABLE IF NOT EXISTS db_ai.ai_mcp_api_keys (
  key_id        VARCHAR(64)  NOT NULL COMMENT 'Key 标识（mk_xxx，页面展示）',
  name          VARCHAR(100) NOT NULL DEFAULT '' COMMENT '备注名称/用途（如 Agent 名称）',
  token_hash    CHAR(64)     NOT NULL COMMENT '明文 token 的 SHA-256（小写 hex），不存明文',
  token_prefix  VARCHAR(24)  NOT NULL DEFAULT '' COMMENT '明文前缀片段（便于辨认）',
  scopes        VARCHAR(64)  NOT NULL DEFAULT 'read' COMMENT '权限范围：read / read,write',
  enabled       TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否启用',
  created_at    BIGINT       NOT NULL COMMENT '创建时间 epoch ms',
  last_used_at  BIGINT       NOT NULL DEFAULT 0 COMMENT '最近使用时间 epoch ms（60秒节流回写）',
  revoked_at    BIGINT       NOT NULL DEFAULT 0 COMMENT '吊销时间 epoch ms（0=未吊销）',
  PRIMARY KEY (key_id),
  UNIQUE KEY uk_token_hash (token_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='MCP调用方API Key（页面生成，仅存哈希）';
