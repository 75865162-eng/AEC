-- 67 - 合并「账目」一级入口到「财务」：账目二级入口全部并入财务，只保留财务一级入口。
-- 背景：一级「账目」(84) 与一级「财务」(1012188) 并存，两者都是财务相关功能，入口重复。
-- 方案：保留 84 / 4 / 216 三个分组节点的 id（角色授权 t_sys_role_menu 按 id 关联，换 id 会丢授权），
--       把「平台账目」(4)、「本地账目」(216) 两个分组整体挂到「财务」(1012188) 下，
--       再删除仅剩空壳的一级「账目」(84)。所有二级/三级页面菜单的 id、path、component 不变。
-- 菜单名在 t_sys_menu 上有唯一键，本脚本不新增任何菜单行，因此不会触发重名冲突。
-- 目标库：db_admin（全限定前缀，migrate.sh 对多库执行时安全；不触碰业务数据）。
-- 幂等：备份表 INSERT IGNORE（仅首次）；UPDATE 带前置条件；DELETE 带条件，可重复执行。
SET NAMES utf8mb4;

-- 1) 备份受影响的分组行（仅一次）
CREATE TABLE IF NOT EXISTS db_admin.t_sys_menu_bak_merge_accounts_20261219 LIKE db_admin.t_sys_menu;
INSERT IGNORE INTO db_admin.t_sys_menu_bak_merge_accounts_20261219
  SELECT * FROM db_admin.t_sys_menu WHERE id IN (4, 84, 216);

-- 2) 平台账目 / 本地账目 挂到 财务 下，排在现有分组（凭证管理/账簿管理/财务报表/台账）之后
UPDATE db_admin.t_sys_menu
   SET parent_id = 1012188, sort = 5, gmt_modified = NOW()
 WHERE id = 4 AND parent_id = 84;

UPDATE db_admin.t_sys_menu
   SET parent_id = 1012188, sort = 6, gmt_modified = NOW()
 WHERE id = 216 AND parent_id = 84;

-- 3) 删除一级「账目」：仅当其下已无任何子菜单时执行（防止误删仍有挂载的入口）
DELETE FROM db_admin.t_sys_menu
 WHERE id = 84
   AND parent_id = 0
   AND NOT EXISTS (SELECT 1 FROM (SELECT id FROM db_admin.t_sys_menu WHERE parent_id = 84) x);

-- 4) 清理 84 的孤儿角色授权（若曾配置过）
DELETE FROM db_admin.t_sys_role_menu WHERE menu_id = 84 AND NOT EXISTS (SELECT 1 FROM db_admin.t_sys_menu WHERE id = 84);
DELETE FROM db_admin.t_role_menu     WHERE menu_id = '84' AND NOT EXISTS (SELECT 1 FROM db_admin.t_sys_menu WHERE id = 84);

-- 执行后需清理 Redis 菜单路由缓存（cacheNames=system，key=user.id）：
--   docker exec <redis容器> redis-cli -a "$REDIS_PASSWORD" --scan --pattern 'system::*' | xargs -r -n1 docker exec <redis容器> redis-cli -a "$REDIS_PASSWORD" DEL
-- 或由任一登录用户调用 GET /admin/api/v1/menus/cleanUserCache 后刷新页面。

-- 复核：应返回 2 行（平台账目/本地账目，parent_id=1012188），且 84 不存在
-- SELECT id, name, parent_id, sort, visible FROM db_admin.t_sys_menu WHERE id IN (4, 84, 216) ORDER BY id;
-- SELECT m.id, m.name FROM db_admin.t_sys_menu m WHERE m.parent_id = 1012188 ORDER BY m.sort, m.id;
