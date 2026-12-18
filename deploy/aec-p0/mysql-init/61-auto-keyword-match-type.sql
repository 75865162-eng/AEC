-- 自动加词：支持匹配方式（精准 EXACT / 词组 PHRASE / 广泛 BROAD）
-- 1) 规则表增加 match_type（默认 EXACT，旧规则全量回填 EXACT）
-- 2) 日志表去重唯一键从 (profileid, adgroupid, queryid) 扩展为包含 match_type，
--    否则同一搜索词加过精准后再加词组/广泛会被误判为「已加过」而跳过。
-- 幂等：MySQL 8 无 ADD COLUMN IF NOT EXISTS，用 information_schema 预检 + 动态 SQL。
SET NAMES utf8mb4;

-- 1) rule.match_type
SET @c1 = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon_adv' AND TABLE_NAME='t_amz_adv_auto_keyword_rule' AND COLUMN_NAME='match_type');
SET @ddl1 = IF(@c1=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_rule ADD COLUMN `match_type` VARCHAR(20) NOT NULL DEFAULT ''EXACT'' COMMENT ''加词匹配方式：EXACT=精准/PHRASE=词组/BROAD=广泛'' AFTER adgroupid',
  'SELECT 1');
PREPARE s FROM @ddl1; EXECUTE s; DEALLOCATE PREPARE s;

UPDATE db_amazon_adv.t_amz_adv_auto_keyword_rule
SET match_type = 'EXACT'
WHERE match_type IS NULL OR match_type = '';

-- 2) log 历史 match_type 回填（防止 NULL 无法进入唯一键判重）
UPDATE db_amazon_adv.t_amz_adv_auto_keyword_log
SET match_type = 'EXACT'
WHERE match_type IS NULL OR match_type = '';

-- 3) log 唯一键扩展为包含 match_type（原索引 3 列 → 目标 4 列）
SET @idx_has_mt = (SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA='db_amazon_adv' AND TABLE_NAME='t_amz_adv_auto_keyword_log'
    AND INDEX_NAME='uk_ak_dedup' AND COLUMN_NAME='match_type');
SET @idx_columns = (SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA='db_amazon_adv' AND TABLE_NAME='t_amz_adv_auto_keyword_log'
    AND INDEX_NAME='uk_ak_dedup');
SET @ddl2 = IF(@idx_columns=3 AND @idx_has_mt=0,
  'ALTER TABLE db_amazon_adv.t_amz_adv_auto_keyword_log DROP INDEX uk_ak_dedup, ADD UNIQUE KEY uk_ak_dedup (profileid, adgroupid, queryid, match_type)',
  'SELECT 1');
PREPARE s FROM @ddl2; EXECUTE s; DEALLOCATE PREPARE s;
