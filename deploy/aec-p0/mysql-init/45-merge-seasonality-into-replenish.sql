-- 45 - 合并「季节预测中心 P1」到「智能补货中心」：下线季节预测中心独立菜单。
-- 背景：季节预测中心与智能补货中心为递进的相似功能（补货依赖预测），
--       已将 P1 需求预测的表格/筛选/重算完整移植进智能补货中心页面的「需求预测」Tab。
--       本脚本仅下线旧独立菜单入口；P1 的后端接口与 product_demand_forecasts 表保留，供合并页复用。
-- 目标菜单：id=1012219, path=/amazon/profit/seasonality, component=amazon/profit/seasonality/index
-- 幂等：先备份到 t_sys_menu_bak_merge_20261215（仅首次），再按 id 删除；可重复执行。
-- 全限定 db_admin. 前缀，migrate.sh 对多库执行时安全；不触碰任何业务数据。
SET NAMES utf8mb4;

-- 1) 备份将下线的菜单行（仅一次）
CREATE TABLE IF NOT EXISTS db_admin.t_sys_menu_bak_merge_20261215 LIKE db_admin.t_sys_menu;
INSERT INTO db_admin.t_sys_menu_bak_merge_20261215
  SELECT * FROM db_admin.t_sys_menu WHERE id = 1012219
    AND NOT EXISTS (SELECT 1 FROM db_admin.t_sys_menu_bak_merge_20261215 b WHERE b.id = 1012219);

-- 2) 删除旧菜单（含其可能的角色授权关联，避免残留孤儿授权）
DELETE FROM db_admin.t_sys_role_menu WHERE menu_id = 1012219;
DELETE FROM db_admin.t_role_menu     WHERE menu_id = '1012219';
DELETE FROM db_admin.t_sys_menu      WHERE id = 1012219;

-- 复核：应返回 0 行
-- SELECT id,name,path FROM db_admin.t_sys_menu WHERE path='/amazon/profit/seasonality';
