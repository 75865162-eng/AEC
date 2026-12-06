-- 22 - 补货结果表补列：suggest_arrive_date（建议最晚到货日期）。
-- 背景：ReplenishResultMapper.batchUpsert 的 INSERT 列含 suggest_arrive_date，
--       但初始 DDL 漏建该列，导致有数据时 INSERT 报 Unknown column。
-- 幂等：按 information_schema 判列存在，缺则 ADD；重复执行无副作用。
-- 全限定 db_amazon. 前缀：migrate.sh 会对多个库执行本目录脚本，对其他库幂等无害。
SET NAMES utf8mb4;
USE db_amazon;
DELIMITER //
DROP PROCEDURE IF EXISTS _add_replenish_suggest_arrive //
CREATE PROCEDURE _add_replenish_suggest_arrive()
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = 'db_amazon' AND TABLE_NAME = 't_replenish_result'
      AND COLUMN_NAME = 'suggest_arrive_date'
  ) THEN
    ALTER TABLE db_amazon.t_replenish_result
      ADD COLUMN `suggest_arrive_date` date DEFAULT NULL
      COMMENT '建议最晚到货日期(需在断货前到货)' AFTER `suggest_ship_date`;
  END IF;
END //
DELIMITER ;
CALL _add_replenish_suggest_arrive();
DROP PROCEDURE IF EXISTS _add_replenish_suggest_arrive;

-- 校验
SHOW COLUMNS FROM db_amazon.t_replenish_result LIKE 'suggest_arrive_date';
