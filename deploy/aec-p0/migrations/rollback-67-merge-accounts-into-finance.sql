-- 手工回滚 67：恢复「账目」一级入口，并把平台账目/本地账目挂回其下（不会自动执行）。
-- 前提：db_admin.t_sys_menu_bak_merge_accounts_20261219 为 67 执行前的备份。
SET NAMES utf8mb4;

-- 1) 恢复 84 / 4 / 216 原行（parent_id、sort 等回到迁移前）
INSERT INTO db_admin.t_sys_menu
  SELECT * FROM db_admin.t_sys_menu_bak_merge_accounts_20261219 WHERE id = 84
    AND NOT EXISTS (SELECT 1 FROM db_admin.t_sys_menu WHERE id = 84);

UPDATE db_admin.t_sys_menu t
  JOIN db_admin.t_sys_menu_bak_merge_accounts_20261219 b ON b.id = t.id
   SET t.parent_id = b.parent_id, t.sort = b.sort, t.gmt_modified = NOW()
 WHERE t.id IN (4, 216) AND t.parent_id = 1012188;

-- 2) 复核：4、216 的 parent_id 应为 84；84 的 parent_id 应为 0
-- SELECT id, name, parent_id, sort FROM db_admin.t_sys_menu WHERE id IN (4, 84, 216) ORDER BY id;
