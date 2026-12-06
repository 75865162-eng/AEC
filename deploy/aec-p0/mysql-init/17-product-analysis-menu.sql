-- 17 - 产品分析（宽表）菜单入口：新增 /amazon/listing/analysisWide，幂等可重复执行。
-- 背景：产品分析页面代码与前端产物已在生产，但菜单为运行时从 db_admin.t_sys_menu 动态读取，
--       存量库需补一条菜单记录 + 角色授权，否则入口不出现。
-- 坑位规避：
--   1) id=1012211 在生产已被"MCP服务配置"占用（本地初始化脚本与生产 id 已分叉），改用 1012213。
--   2) name 为唯一索引，用 INSERT IGNORE，已存在则不覆盖、不报错。
--   3) 中文名用 UNHEX(正确 UTF-8 字节) 写入，规避 mysql 客户端非 utf8mb4 连接导致的二次编码乱码。
--      hex('产品分析') = E4BAA7E59381E58886E69E90
--   4) 若历史库已存在该 id 但 name 为乱码(Windows-1252 二次编码)，就地纠正，幂等。
-- 全限定 db_admin. 前缀：migrate.sh 会对 db_admin 与 db_ai 都执行本目录脚本，对 db_ai 亦幂等无害。
SET NAMES utf8mb4;

-- 1) 菜单记录（不存在则插入；存在则不覆盖）
INSERT IGNORE INTO db_admin.t_sys_menu
  (`id`,`name`,`parent_id`,`apppath`,`path`,`component`,`icon`,`appicon`,`sort`,`visible`,`redirect`,`runui`,`runapp`,`gmt_create`,`gmt_modified`,`oldid`)
VALUES
  (1012213, UNHEX('E4BAA7E59381E58886E69E90'), 2, NULL,
   '/amazon/listing/analysisWide','amazon/listing/analysisWide/index','TrendCharts','',321,1,'',b'1',NULL,NOW(),NOW(),NULL);

-- 2) 历史乱码纠正（仅当 name 为已知的二次编码字节时修正，避免误改正常值）
UPDATE db_admin.t_sys_menu
   SET name = UNHEX('E4BAA7E59381E58886E69E90')
 WHERE id = 1012213
   AND HEX(name) = 'C3A4C2BAC2A7C3A5E2809CC281C3A5CB86E280A0C3A6C5BEC290';

-- 3) 角色授权：菜单按 t_sys_role_menu + t_user_role 过滤，需绑角色才可见。
--    授权给当前全部已有角色（从既有授权记录取 distinct role_id），避免依赖具体角色主键，
--    全新库/存量库均幂等；INSERT IGNORE 防重复。
INSERT IGNORE INTO db_admin.t_sys_role_menu (`role_id`,`menu_id`)
SELECT DISTINCT rm.role_id, 1012213
  FROM db_admin.t_sys_role_menu rm
 WHERE rm.role_id IS NOT NULL;

-- 4) 校验
SELECT id, name, HEX(name) AS name_hex, parent_id, path, component, visible
  FROM db_admin.t_sys_menu WHERE id = 1012213;
SELECT role_id, menu_id FROM db_admin.t_sys_role_menu WHERE menu_id = 1012213;
