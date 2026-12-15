-- 回退 018：恢复旧版简化阈值四列（仅结构，不恢复历史数据）
USE db_amazon_adv;

SET @db := 'db_amazon_adv';

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='min_clicks');
SET @sql = IF(@c=0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN min_clicks INT NULL AFTER adgroupid', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='min_conversions');
SET @sql = IF(@c=0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN min_conversions INT NULL AFTER min_clicks', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='max_acos');
SET @sql = IF(@c=0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN max_acos DECIMAL(10,4) NULL AFTER min_conversions', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='lookback_days');
SET @sql = IF(@c=0, 'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN lookback_days INT NULL AFTER max_acos', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
