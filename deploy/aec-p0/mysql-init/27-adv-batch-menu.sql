-- 广告批量调整中心菜单入口：新增 /amazon/a/batch，挂到父菜单133（分类广告，与广告操作记录同级）。
-- 幂等：INSERT IGNORE（name为唯一索引）；中文名用UNHEX规避二次编码乱码；全限定db_admin.前缀。
-- 坑位：1012214已被补货建议占用，本功能用1012215。
SET NAMES utf8mb4;

-- name='批量调整任务' utf8mb4 hex
-- 批量调整任务 => E689B9 E9878F E8B083 E695B4 E4BBBB E58AA1
INSERT IGNORE INTO db_admin.t_sys_menu
  (`id`,`name`,`parent_id`,`apppath`,`path`,`component`,`icon`,`appicon`,`sort`,`visible`,`redirect`,`runui`,`runapp`,`gmt_create`,`gmt_modified`,`oldid`)
VALUES
  (1012215, UNHEX('E689B9E9878FE8B083E695B4E4BBBBE58AA1'), 133, NULL,
   '/amazon/a/batch','amazon/advertisement/batch_task/index','DataAnalysis','',414,1,'',b'1',NULL,NOW(),NOW(),NULL);

-- 角色授权：授权给当前全部已有角色，幂等
INSERT IGNORE INTO db_admin.t_sys_role_menu (`role_id`,`menu_id`)
SELECT DISTINCT rm.role_id, 1012215
  FROM db_admin.t_sys_role_menu rm
 WHERE rm.role_id IS NOT NULL;

-- 校验
SELECT id, name, parent_id, path, component, visible FROM db_admin.t_sys_menu WHERE id = 1012215;
