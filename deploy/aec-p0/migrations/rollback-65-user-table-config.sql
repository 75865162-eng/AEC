-- 手工回滚（不会自动执行）：仅删除本次新增的账号级表格列配置表。
DROP TABLE IF EXISTS `db_admin`.`t_sys_user_table_config`;
