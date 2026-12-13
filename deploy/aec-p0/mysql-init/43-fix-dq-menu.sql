-- 43 - 修复「数据质量与状态监测中心」菜单：从一级移到「销售」(121)二级 + 修正组件路径。
-- 背景（来自 42-dq-menu.sql 的两处错误）：
--   1) parent_id=0 被插成一级菜单，出现在「销售」与「广告」之间；用户确认应归到「销售」二级。
--   2) component='amazon/dq/center' 对应的 views/amazon/dq/center.vue 并不存在
--      （实际文件为 views/amazon/dq/index.vue），动态路由 import.meta.glob 取到 undefined，导致点击无法进入。
-- 修正：parent_id=121、component='amazon/dq/index'、sort=38（排在销售二级现有项之后）。
-- 幂等：UPDATE 带条件，可重复执行；全限定 db_admin. 前缀，migrate.sh 对多库执行时安全。
-- 注意：不修改 42-dq-menu.sql 本身（避免 checksum 漂移导致 migrate.sh 拒绝执行）；
--       本脚本同时覆盖存量库（UPDATE）与全新安装（42 插入后由本脚本修正）。
SET NAMES utf8mb4;

UPDATE db_admin.t_sys_menu
   SET parent_id = 121,
       component = 'amazon/dq/index',
       sort = 38,
       gmt_modified = NOW()
 WHERE id = 1012250
   AND (parent_id <> 121 OR component <> 'amazon/dq/index' OR sort <> 38);

-- 复核：确认已挂到销售(121)下且组件路径正确
SELECT id, name, parent_id, path, component, sort
  FROM db_admin.t_sys_menu
 WHERE id = 1012250;
