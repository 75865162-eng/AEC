-- 回滚 DHC 一级菜单（放置 migrations/，不自动执行；需人工调用）
SET NAMES utf8mb4;
DELETE FROM db_admin.t_sys_role_menu WHERE menu_id=1012250;
DELETE FROM db_admin.t_sys_menu WHERE id=1012250;
SELECT '=== DHC menu rollback done ===' AS result;
