-- 自动加词：大白话定时计划 + 竞价方式（页面固定竞价 / 广告组默认竞价）
-- 背景：
--   1) 规则表原只有 cron 文本，前端只能让用户手写 cron；现改为「每 N 小时执行一次」
--      或「每 N 天执行 M 次」，后端按结构化字段生成 cron 并在 executeAll 中按规则到期执行。
--   2) 原写入亚马逊固定用规则 default_bid；现支持选择广告组当前默认竞价（bid_mode=ADGROUP_DEFAULT）。
-- 幂等：MySQL 8 无 ADD COLUMN IF NOT EXISTS，用 information_schema 预检 + 动态 SQL。
SET NAMES utf8mb4;

-- 1) bid_mode
SET @c1 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon_adv' AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='bid_mode');
SET @ddl1 = IF(@c1=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN `bid_mode` VARCHAR(20) NOT NULL DEFAULT ''FIXED'' COMMENT ''竞价方式：FIXED=页面固定竞价/ADGROUP_DEFAULT=广告组默认竞价'' AFTER default_bid',
  'SELECT 1');
PREPARE s FROM @ddl1; EXECUTE s; DEALLOCATE PREPARE s;

-- 2) schedule_type
SET @c2 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon_adv' AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='schedule_type');
SET @ddl2 = IF(@c2=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN `schedule_type` VARCHAR(20) NULL COMMENT ''定时类型：DAYS_TIMES=每N天M次/INTERVAL_HOURS=每N小时一次'' AFTER cron',
  'SELECT 1');
PREPARE s FROM @ddl2; EXECUTE s; DEALLOCATE PREPARE s;

-- 3) interval_hours
SET @c3 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon_adv' AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='interval_hours');
SET @ddl3 = IF(@c3=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN `interval_hours` INT NULL COMMENT ''每N小时执行一次'' AFTER schedule_type',
  'SELECT 1');
PREPARE s FROM @ddl3; EXECUTE s; DEALLOCATE PREPARE s;

-- 4) every_days
SET @c4 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon_adv' AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='every_days');
SET @ddl4 = IF(@c4=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN `every_days` INT NULL COMMENT ''每N天执行'' AFTER interval_hours',
  'SELECT 1');
PREPARE s FROM @ddl4; EXECUTE s; DEALLOCATE PREPARE s;

-- 5) times_per_day
SET @c5 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon_adv' AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='times_per_day');
SET @ddl5 = IF(@c5=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN `times_per_day` INT NULL COMMENT ''每N天执行M次'' AFTER every_days',
  'SELECT 1');
PREPARE s FROM @ddl5; EXECUTE s; DEALLOCATE PREPARE s;

-- 6) start_time
SET @c6 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon_adv' AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='start_time');
SET @ddl6 = IF(@c6=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN `start_time` VARCHAR(5) NULL COMMENT ''每天执行时段起点 HH:mm'' AFTER times_per_day',
  'SELECT 1');
PREPARE s FROM @ddl6; EXECUTE s; DEALLOCATE PREPARE s;

-- 7) 旧规则回填大白话定时字段（只处理默认 cron=每天6点一次，其余由前端从 cron 反推展示）
UPDATE db_amazon_adv.t_amz_adv_auto_keyword_rule
SET schedule_type='DAYS_TIMES', interval_hours=6, every_days=1, times_per_day=1, start_time='06:00'
WHERE schedule_type IS NULL AND cron = '0 0 6 * * ?';

-- 8) 总调度入口由每天 6/12/18 点（只跑固定时刻）改为每 5 分钟检查一次：
--    到点判断放在 AutoKeywordServiceImpl.executeAll 里按各规则自身计划执行。
--    若不改，规则里设置「每 2 小时/每天 3 次(06/14/22)」等时间点永远不会被触发。
UPDATE db_admin.t_sys_quartz_task
SET cron = '0 */5 * * * ?',
    description = '自动加词-每5分钟检查各规则是否到点并按规则定时计划执行'
WHERE id = 292 AND path LIKE '%autoKeyword/executeAll%';
