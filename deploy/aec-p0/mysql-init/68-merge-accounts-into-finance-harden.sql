-- 68 - 「账目」合并到「财务」的加固迁移（幂等，可重复执行）。
-- 目的：确保任何生产库状态下都只剩「财务」一个一级入口，并保证普通账号不丢入口。
--   1) 把「账目」(84) 下残留的所有直接子菜单并入「财务」(1012188)，排在其现有分组之后；
--      （67 已迁走平台账目 4 / 本地账目 216；本步兜住线上通过菜单管理手工新增的子项）
--   2) 为原本拥有「账目」(84) 授权的角色补上「财务」(1012188) 授权，避免迁移后普通账号看不到入口；
--   3) 删除已无子项的一级「账目」(84) 及其孤儿授权。
-- 全限定 db_admin. 前缀；仅改菜单与角色-菜单关联，不触碰业务数据。
SET NAMES utf8mb4;

-- 1) 备份残留行（与 67 共用备份表，仅首次）
CREATE TABLE IF NOT EXISTS db_admin.t_sys_menu_bak_merge_accounts_20261219 LIKE db_admin.t_sys_menu;
INSERT IGNORE INTO db_admin.t_sys_menu_bak_merge_accounts_20261219
  SELECT * FROM db_admin.t_sys_menu WHERE id = 84 OR parent_id = 84;

-- 2) 残留子菜单并入财务：排序接在该一级现有最大 sort 之后
SET @base = (SELECT COALESCE(MAX(sort), 0) FROM db_admin.t_sys_menu WHERE parent_id = 1012188);
UPDATE db_admin.t_sys_menu t
  JOIN (
    SELECT id, ROW_NUMBER() OVER (ORDER BY sort, id) AS rn
      FROM db_admin.t_sys_menu
     WHERE parent_id = 84
  ) x ON x.id = t.id
   SET t.parent_id = 1012188,
       t.sort = @base + x.rn,
       t.gmt_modified = NOW();

-- 3) 角色授权补齐：曾拥有「账目」的角色，补「财务」一级授权
INSERT IGNORE INTO db_admin.t_sys_role_menu (role_id, menu_id)
  SELECT DISTINCT rm.role_id, 1012188
    FROM db_admin.t_sys_role_menu rm
   WHERE rm.menu_id = 84;

-- 4) 删除一级「账目」（仅在已无子项时）
DELETE FROM db_admin.t_sys_menu
 WHERE id = 84
   AND parent_id = 0
   AND NOT EXISTS (SELECT 1 FROM (SELECT id FROM db_admin.t_sys_menu WHERE parent_id = 84) x);

-- 5) 清理 84 的孤儿授权
DELETE FROM db_admin.t_sys_role_menu WHERE menu_id = 84 AND NOT EXISTS (SELECT 1 FROM db_admin.t_sys_menu WHERE id = 84);
DELETE FROM db_admin.t_role_menu     WHERE menu_id = '84' AND NOT EXISTS (SELECT 1 FROM db_admin.t_sys_menu WHERE id = 84);

-- 执行后清理 Redis 菜单路由缓存（cacheNames=system，key=user.id）：
--   docker exec <redis容器> redis-cli -a "$REDIS_PASSWORD" --scan --pattern 'system::*' | xargs -r -n1 docker exec <redis容器> redis-cli -a "$REDIS_PASSWORD" DEL

-- 复核：84 应不存在；财务下应含 凭证管理/账簿管理/财务报表/台账/平台账目/本地账目/配置
-- SELECT id, name, parent_id, sort FROM db_admin.t_sys_menu WHERE id = 84 OR parent_id = 1012188 ORDER BY parent_id, sort, id;
-- SELECT COUNT(*) AS left_children_of_84 FROM db_admin.t_sys_menu WHERE parent_id = 84;
