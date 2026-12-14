-- 自动加词条件组 DSL + 执行设置（P1/P2）
-- 幂等：MySQL 无 ADD COLUMN IF NOT EXISTS，用 information_schema 预检 + 动态 SQL。
-- 双轨：condition_groups 为 NULL 的旧规则继续走原扁平阈值逻辑。
USE db_amazon_adv;

SET @db := 'db_amazon_adv';

-- 0. 表不存在时先建（本地/全新环境）；已存在的生产表不动，下面用 ADD COLUMN 增量兼容
CREATE TABLE IF NOT EXISTS db_amazon_adv.t_amz_adv_auto_keyword_rule (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  profileid BIGINT,
  companyid VARCHAR(64),
  rule_name VARCHAR(128),
  campaignid BIGINT,
  adgroupid BIGINT,
  min_clicks INT,
  min_conversions INT,
  max_acos DECIMAL(10,4),
  lookback_days INT,
  default_bid DECIMAL(10,4),
  max_add_per_run INT,
  cron VARCHAR(64),
  condition_groups TEXT COMMENT '条件组DSL(JSON)，NULL时回退旧阈值',
  exec_mode VARCHAR(16) DEFAULT 'AUTO' COMMENT 'AUTO/MANUAL',
  fail_action VARCHAR(16) DEFAULT 'OFF' COMMENT 'OFF/ON_FAILURE',
  rule_state VARCHAR(16),
  last_run_time DATETIME,
  created_date DATETIME,
  updated_date DATETIME
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动加词规则';

-- 1. condition_groups TEXT
SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='condition_groups');
SET @sql = IF(@c=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN condition_groups TEXT NULL COMMENT "条件组DSL(JSON)，NULL时回退旧阈值" AFTER cron',
  'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 2. exec_mode
SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='exec_mode');
SET @sql = IF(@c=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN exec_mode VARCHAR(16) DEFAULT "AUTO" COMMENT "AUTO/MANUAL" AFTER condition_groups',
  'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 3. fail_action
SET @c = (SELECT COUNT(*) FROM information_schema.COLUMNS
          WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='fail_action');
SET @sql = IF(@c=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN fail_action VARCHAR(16) DEFAULT "OFF" COMMENT "OFF/ON_FAILURE" AFTER exec_mode',
  'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;

-- 4. 日志表兜底建表（本地/全新环境）
CREATE TABLE IF NOT EXISTS db_amazon_adv.t_amz_adv_auto_keyword_log (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  rule_id BIGINT,
  profileid BIGINT,
  queryid BIGINT,
  query_text VARCHAR(512),
  campaignid BIGINT,
  adgroupid BIGINT,
  keyword_text VARCHAR(512),
  match_type VARCHAR(16),
  bid DECIMAL(10,4),
  clicks INT,
  cost DECIMAL(14,4),
  sales DECIMAL(14,4),
  conversions INT,
  acos DECIMAL(10,4),
  action VARCHAR(32),
  reason VARCHAR(512),
  keyword_id BIGINT,
  exec_time DATETIME,
  UNIQUE KEY uk_rule_adgroup_query (rule_id, adgroupid, queryid)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动加词执行日志';

-- 校验
SELECT COLUMN_NAME, COLUMN_TYPE FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA=@db AND TABLE_NAME='t_amz_adv_auto_keyword_rule'
  AND COLUMN_NAME IN ('condition_groups','exec_mode','fail_action');
