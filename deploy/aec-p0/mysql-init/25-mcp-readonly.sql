-- P0 数据底座：多宝鱼 data_* 工具专用【只读】数据库账号
-- 用途：aec-ai 的 StoreDataTools.data_query 以只读账号查业务库，杜绝 AI 误写生产库。
-- 执行：mysql -uroot -p < 25-mcp-readonly.sql
-- 注意：密码请改为强密码，并同步写入 aec-ai 启动参数 ai.datasource.biz.password（或 config/ai.env）。

CREATE USER IF NOT EXISTS 'aec_mcp_ro'@'127.0.0.1' IDENTIFIED BY 'CHANGE_ME_STRONG_PASSWORD';

-- 只授予业务库只读权限；不含 db_ai（AI 持久化库），更不含任何写/DDL 权限。
GRANT SELECT ON db_amazon.*      TO 'aec_mcp_ro'@'127.0.0.1';
GRANT SELECT ON db_amazon_adv.*  TO 'aec_mcp_ro'@'127.0.0.1';
GRANT SELECT ON db_erp.*         TO 'aec_mcp_ro'@'127.0.0.1';
GRANT SELECT ON db_finance.*     TO 'aec_mcp_ro'@'127.0.0.1';
GRANT SELECT ON db_admin.*       TO 'aec_mcp_ro'@'127.0.0.1';

FLUSH PRIVILEGES;

-- 验证（应只列出 SELECT 权限）：
-- SHOW GRANTS FOR 'aec_mcp_ro'@'127.0.0.1';
