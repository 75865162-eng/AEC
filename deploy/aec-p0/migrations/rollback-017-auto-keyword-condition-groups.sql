-- 回滚 P1/P2：删除条件组 DSL 与执行设置列
USE db_amazon_adv;

SET @db := 'db_amazon_adv';

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='condition_groups');
SET @sql = IF(@c>0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule DROP COLUMN condition_groups', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='exec_mode');
SET @sql = IF(@c>0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule DROP COLUMN exec_mode', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='fail_action');
SET @sql = IF(@c>0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule DROP COLUMN fail_action', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
