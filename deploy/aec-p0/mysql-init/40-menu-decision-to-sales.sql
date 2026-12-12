-- 经营决策驾驶舱 / AI决策任务中心：从一级"广告"(61) 移到一级"销售"(121)
-- 生成 2026-12-13；幂等，可重复执行；不触碰业务数据，仅改菜单归属与排序。
SET NAMES utf8mb4;

UPDATE db_admin.t_sys_menu SET parent_id=121, sort=36, gmt_modified=NOW()
 WHERE id=1012222 AND parent_id<>121;

UPDATE db_admin.t_sys_menu SET parent_id=121, sort=37, gmt_modified=NOW()
 WHERE id=1012220 AND parent_id<>121;

-- 复核：两个入口均挂在 121 下
-- SELECT id,name,parent_id,sort,visible FROM db_admin.t_sys_menu WHERE id IN (1012220,1012222);
