-- 手工回滚 68：把由 68 并入「财务」的「账目」子菜单退回「账目」，并恢复一级「账目」行（不会自动执行）。
-- 依赖 67/68 的备份表 db_admin.t_sys_menu_bak_merge_accounts_20261219。
SET NAMES utf8mb4;

-- 1) 恢复一级「账目」(84) 原行
INSERT INTO db_admin.t_sys_menu
  SELECT * FROM db_admin.t_sys_menu_bak_merge_accounts_20261219 WHERE id = 84
    AND NOT EXISTS (SELECT 1 FROM db_admin.t_sys_menu WHERE id = 84);

-- 2) 备份中原本挂在 84 下、但当前挂在 1012188 下的子菜单，退回 84（平台账目/本地账目除外，由 rollback-67 负责）
UPDATE db_admin.t_sys_menu t
  JOIN db_admin.t_sys_menu_bak_merge_accounts_20261219 b ON b.id = t.id
   SET t.parent_id = b.parent_id, t.sort = b.sort, t.gmt_modified = NOW()
 WHERE b.parent_id = 84
   AND t.id NOT IN (4, 216)
   AND t.parent_id = 1012188;

-- 3) 复核：4/216 仍由 rollback-67 处理；本脚本只兜住 68 迁走的其它子项
-- SELECT id, name, parent_id, sort FROM db_admin.t_sys_menu WHERE parent_id IN (84, 1012188) ORDER BY parent_id, sort, id;
