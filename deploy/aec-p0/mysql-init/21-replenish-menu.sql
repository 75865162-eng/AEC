-- 21 - 补货建议菜单入口：新增 /amazon/sales/replenish，幂等可重复执行。
-- 背景：菜单运行时从 db_admin.t_sys_menu 动态读取，存量库需补菜单记录 + 角色授权，否则入口不出现。
-- 坑位规避（沿用脚本17 的模式）：
--   1) id=1012211 生产已被 MCP服务配置占用、1012213 已被产品分析宽表占用，补货建议用 1012214。
--   2) name 为唯一索引，用 INSERT IGNORE，已存在则不覆盖、不报错。
--   3) 中文名用 UNHEX(正确 UTF-8 字节) 写入，规避二次编码乱码。hex('补货建议')=E8A1A5E8B4A7E5BBBAE8AEAE
-- 全限定 db_admin. 前缀：migrate.sh 会对多个库执行本目录脚本，对其他库亦幂等无害。
SET NAMES utf8mb4;

-- 1) 菜单记录（不存在则插入；存在则不覆盖）
INSERT IGNORE INTO db_admin.t_sys_menu
  (`id`,`name`,`parent_id`,`apppath`,`path`,`component`,`icon`,`appicon`,`sort`,`visible`,`redirect`,`runui`,`runapp`,`gmt_create`,`gmt_modified`,`oldid`)
VALUES
  (1012214, UNHEX('E8A1A5E8B4A7E5BBBAE8AEAE'), 2, NULL,
   '/amazon/sales/replenish','amazon/sales/replenish/index','SalesReport','',321,1,'',b'1',NULL,NOW(),NOW(),NULL);

-- 2) 角色授权：授权给当前全部已有角色，避免依赖具体角色主键，幂等。
INSERT IGNORE INTO db_admin.t_sys_role_menu (`role_id`,`menu_id`)
SELECT DISTINCT rm.role_id, 1012214
  FROM db_admin.t_sys_role_menu rm
 WHERE rm.role_id IS NOT NULL;

-- 3) 校验
SELECT id, name, HEX(name) AS name_hex, parent_id, path, component, visible
  FROM db_admin.t_sys_menu WHERE id = 1012214;
SELECT role_id, menu_id FROM db_admin.t_sys_role_menu WHERE menu_id = 1012214;
