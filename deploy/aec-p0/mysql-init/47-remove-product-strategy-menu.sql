-- 47 - 下线「商品策略中心」独立菜单入口（已合并到「本地产品」）。
-- 背景：商品策略中心的策略标签/淡旺季等能力已并入本地产品页（baseinfo/material），
--       保留独立入口会让用户误以为仍是两套功能。本脚本仅下线菜单入口，
--       后端接口与相关数据（含策略标签、预测表）全部保留，供合并后的本地产品页继续复用。
-- 目标菜单：id=1012218, path=/amazon/profit/strategy, component=amazon/profit/product_strategy/index
-- 幂等：先备份到 t_sys_menu_bak_remove_strategy_20261216（仅首次），再按 id 删除；可重复执行。
-- 全限定 db_admin. 前缀，migrate.sh 对多库执行时安全；不触碰任何业务数据。
-- 参照先例：45-merge-seasonality-into-replenish.sql（同构下线季节预测中心菜单）。
SET NAMES utf8mb4;

-- 1) 备份将下线的菜单行（仅一次）
CREATE TABLE IF NOT EXISTS db_admin.t_sys_menu_bak_remove_strategy_20261216 LIKE db_admin.t_sys_menu;
INSERT INTO db_admin.t_sys_menu_bak_remove_strategy_20261216
  SELECT * FROM db_admin.t_sys_menu WHERE id = 1012218
    AND NOT EXISTS (SELECT 1 FROM db_admin.t_sys_menu_bak_remove_strategy_20261216 b WHERE b.id = 1012218);

-- 2) 删除旧菜单（含其角色授权关联，避免残留孤儿授权）
DELETE FROM db_admin.t_sys_role_menu WHERE menu_id = 1012218;
DELETE FROM db_admin.t_role_menu     WHERE menu_id = '1012218';
DELETE FROM db_admin.t_sys_menu      WHERE id = 1012218;

-- 复核：应返回 0 行
-- SELECT id,name,path FROM db_admin.t_sys_menu WHERE path='/amazon/profit/strategy';
