-- 回滚 022-replenish-history-weight：删除本次新增列（只删列，不碰既有数据）
SET NAMES utf8mb4;

SET @c1=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='hist_coef');
SET @s1=IF(@c1>0,'ALTER TABLE db_amazon.t_replenish_result DROP COLUMN hist_coef','SELECT 1');
PREPARE st FROM @s1; EXECUTE st; DEALLOCATE PREPARE st;

SET @c2=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='hist_index');
SET @s2=IF(@c2>0,'ALTER TABLE db_amazon.t_replenish_result DROP COLUMN hist_index','SELECT 1');
PREPARE st FROM @s2; EXECUTE st; DEALLOCATE PREPARE st;

SET @c3=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='sys_index');
SET @s3=IF(@c3>0,'ALTER TABLE db_amazon.t_replenish_result DROP COLUMN sys_index','SELECT 1');
PREPARE st FROM @s3; EXECUTE st; DEALLOCATE PREPARE st;

SET @c4=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='history_data_status');
SET @s4=IF(@c4>0,'ALTER TABLE db_amazon.t_replenish_result DROP COLUMN history_data_status','SELECT 1');
PREPARE st FROM @s4; EXECUTE st; DEALLOCATE PREPARE st;

SET @c5=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='history_detail');
SET @s5=IF(@c5>0,'ALTER TABLE db_amazon.t_replenish_result DROP COLUMN history_detail','SELECT 1');
PREPARE st FROM @s5; EXECUTE st; DEALLOCATE PREPARE st;

SET @c6=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_result' AND COLUMN_NAME='calc_version');
SET @s6=IF(@c6>0,'ALTER TABLE db_amazon.t_replenish_result DROP COLUMN calc_version','SELECT 1');
PREPARE st FROM @s6; EXECUTE st; DEALLOCATE PREPARE st;

SET @c7=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_config' AND COLUMN_NAME='season_source');
SET @s7=IF(@c7>0,'ALTER TABLE db_amazon.t_replenish_config DROP COLUMN season_source','SELECT 1');
PREPARE st FROM @s7; EXECUTE st; DEALLOCATE PREPARE st;

SET @c8=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_config' AND COLUMN_NAME='history_weight_enabled');
SET @s8=IF(@c8>0,'ALTER TABLE db_amazon.t_replenish_config DROP COLUMN history_weight_enabled','SELECT 1');
PREPARE st FROM @s8; EXECUTE st; DEALLOCATE PREPARE st;

SET @c9=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_config' AND COLUMN_NAME='hist_influence_weight');
SET @s9=IF(@c9>0,'ALTER TABLE db_amazon.t_replenish_config DROP COLUMN hist_influence_weight','SELECT 1');
PREPARE st FROM @s9; EXECUTE st; DEALLOCATE PREPARE st;

SET @c10=(SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='t_replenish_config' AND COLUMN_NAME='hist_window_months');
SET @s10=IF(@c10>0,'ALTER TABLE db_amazon.t_replenish_config DROP COLUMN hist_window_months','SELECT 1');
PREPARE st FROM @s10; EXECUTE st; DEALLOCATE PREPARE st;

SELECT '022 rollback applied' AS status;
