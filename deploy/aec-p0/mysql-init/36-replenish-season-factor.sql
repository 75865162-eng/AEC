-- 补货淡旺季影响因子：全局配置开关/强度 + 结果表计算过程追溯列
-- 公式：基准=近30天销量；预估月销量=近30天销量×(到货月档位/当前月档位)
--       影响因子=1+(档位比-1)×强度；强度默认0/开关默认关 => 对现有补货量零影响
-- 幂等：存在则跳过；本脚本经 db_admin/db_ai 连接执行，跨库用 db_amazon. 全限定名。
SET NAMES utf8mb4;

-- ===== t_replenish_config 全局配置 =====
SET @c1 = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_config' AND COLUMN_NAME='season_enabled');
SET @s1 = IF(@c1=0,
  'ALTER TABLE db_amazon.t_replenish_config ADD COLUMN `season_enabled` bit(1) NOT NULL DEFAULT b''0'' COMMENT ''是否启用淡旺季影响因子:0关闭 1启用'' AFTER `warn_days`',
  'SELECT 1');
PREPARE st FROM @s1; EXECUTE st; DEALLOCATE PREPARE st;

SET @c2 = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_config' AND COLUMN_NAME='season_intensity');
SET @s2 = IF(@c2=0,
  'ALTER TABLE db_amazon.t_replenish_config ADD COLUMN `season_intensity` decimal(5,2) NOT NULL DEFAULT 0.00 COMMENT ''淡旺季影响强度0~1,0=不影响'' AFTER `season_enabled`',
  'SELECT 1');
PREPARE st FROM @s2; EXECUTE st; DEALLOCATE PREPARE st;

-- ===== t_replenish_result 计算结果追溯 =====
SET @r1 = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='base_month_sales');
SET @q1 = IF(@r1=0,
  'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN `base_month_sales` decimal(12,2) DEFAULT NULL COMMENT ''基准月销量(近30天)'' AFTER `data_cutoff`',
  'SELECT 1');
PREPARE st FROM @q1; EXECUTE st; DEALLOCATE PREPARE st;

SET @r2 = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='current_month_tier');
SET @q2 = IF(@r2=0,
  'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN `current_month_tier` int DEFAULT NULL COMMENT ''当前月档位'' AFTER `base_month_sales`',
  'SELECT 1');
PREPARE st FROM @q2; EXECUTE st; DEALLOCATE PREPARE st;

SET @r3 = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='target_month_tier');
SET @q3 = IF(@r3=0,
  'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN `target_month_tier` int DEFAULT NULL COMMENT ''到货月档位'' AFTER `current_month_tier`',
  'SELECT 1');
PREPARE st FROM @q3; EXECUTE st; DEALLOCATE PREPARE st;

SET @r4 = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='season_intensity');
SET @q4 = IF(@r4=0,
  'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN `season_intensity` decimal(5,2) DEFAULT NULL COMMENT ''本次应用的影响强度快照'' AFTER `target_month_tier`',
  'SELECT 1');
PREPARE st FROM @q4; EXECUTE st; DEALLOCATE PREPARE st;

SET @r5 = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='season_factor');
SET @q5 = IF(@r5=0,
  'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN `season_factor` decimal(10,4) DEFAULT NULL COMMENT ''淡旺季影响因子=1+(档位比-1)×强度'' AFTER `season_intensity`',
  'SELECT 1');
PREPARE st FROM @q5; EXECUTE st; DEALLOCATE PREPARE st;

SET @r6 = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='forecast_month_sales');
SET @q6 = IF(@r6=0,
  'ALTER TABLE db_amazon.t_replenish_result ADD COLUMN `forecast_month_sales` decimal(12,2) DEFAULT NULL COMMENT ''到货月预估月销量=近30天销量×档位比'' AFTER `season_factor`',
  'SELECT 1');
PREPARE st FROM @q6; EXECUTE st; DEALLOCATE PREPARE st;
