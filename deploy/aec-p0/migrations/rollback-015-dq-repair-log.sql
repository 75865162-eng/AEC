-- 回滚 DHC 补录审计留痕表（受控手动执行）
-- 仅删除本中心自建的审计表，不触碰任何业务表。
SET NAMES utf8mb4;

DROP TABLE IF EXISTS db_amazon.t_dq_repair_log;

SELECT '=== DHC repair-log rollback done ===' AS result;
