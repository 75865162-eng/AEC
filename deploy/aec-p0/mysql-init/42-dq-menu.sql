-- AEC 数据质量与状态监测中心（Data Health Center）一级菜单
-- 一级战略入口，parent_id=0；幂等 INSERT IGNORE；显式授权超级管理员角色。
-- 全限定 db_admin.，避免 migrate.sh 对多库执行时误操作。
SET NAMES utf8mb4;

-- 一级菜单（id 1012250 未被占用；参考现有 10122xx 编号段）
INSERT IGNORE INTO db_admin.t_sys_menu
  (`id`,`name`,`parent_id`,`path`,`component`,`icon`,`sort`,`visible`,`gmt_create`,`gmt_modified`)
VALUES
  (1012250,'数据质量与状态监测中心',0,'/amazon/dq/center','amazon/dq/center','DataAnalysis',5,1,NOW(),NOW());

-- 超级管理员角色授权（与 AI模型配置等同角色）
INSERT IGNORE INTO db_admin.t_sys_role_menu (`role_id`,`menu_id`) VALUES (26138972975989600, 1012250);

SELECT '=== DHC menu applied ===' AS result;
