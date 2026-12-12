-- 回滚：经营决策驾驶舱 / AI决策任务中心 回到一级"广告"(61)
-- 仅改菜单归属与排序，不动业务数据。幂等。
SET NAMES utf8mb4;

UPDATE db_admin.t_sys_menu SET parent_id=61, sort=418, gmt_modified=NOW()
 WHERE id=1012222 AND parent_id=121;

UPDATE db_admin.t_sys_menu SET parent_id=61, sort=419, gmt_modified=NOW()
 WHERE id=1012220 AND parent_id=121;
