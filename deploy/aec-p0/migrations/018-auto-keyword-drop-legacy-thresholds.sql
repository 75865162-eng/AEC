-- 自动加词：删除旧版简化阈值字段（min_clicks/min_conversions/max_acos/lookback_days）
-- 背景：已全面改用条件组 DSL（condition_groups）单轨筛选，旧扁平阈值不再参与任何执行逻辑，
--       前端表单、实体、Mapper 均已移除。本脚本仅清理数据库中不再使用的四列。
-- 幂等：MySQL 无 DROP COLUMN IF EXISTS，用 information_schema 预检 + 动态 SQL。
-- 注意：执行前请确认无其它历史程序读取这四列；回退见 rollback-018-auto-keyword-drop-legacy-thresholds.sql。
USE db_amazon_adv;

SET @db := 'db_amazon_adv';

-- 1. min_clicks
SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='min_clicks');
SET @sql = IF(@c>0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule DROP COLUMN min_clicks', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 2. min_conversions
SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='min_conversions');
SET @sql = IF(@c>0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule DROP COLUMN min_conversions', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 3. max_acos
SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='max_acos');
SET @sql = IF(@c>0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule DROP COLUMN max_acos', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 4. lookback_days
SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='lookback_days');
SET @sql = IF(@c>0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule DROP COLUMN lookback_days', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 校验：下面四列应查不到（结果为空即清理完成）
SELECT COLUMN_NAME FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule'
  AND COLUMN_NAME IN ('min_clicks','min_conversions','max_acos','lookback_days');
