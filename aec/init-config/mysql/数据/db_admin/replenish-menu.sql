-- ============================================
-- 补货建议 菜单SQL
-- 说明: 在"销售/listing"分组(parentid=2)下新增"补货建议"页面
--       与 销售报表(39)/销售计划(106)/销量详情(114) 并列
-- 视图路径对应: src/views/amazon/sales/replenish/index.vue
-- 执行方式: 在 db_admin 数据库中执行
-- 幂等: name 为唯一索引，INSERT IGNORE 已存在则跳过、不覆盖
-- 坑位规避: id=1012211 生产已被 MCP服务配置占用、1012213 已被产品分析宽表占用，
--           故补货建议用 1012214；中文名用 UNHEX 防二次编码乱码。
-- ============================================
SET NAMES utf8mb4;

INSERT IGNORE INTO `t_sys_menu`
(`id`, `name`, `parent_id`, `apppath`, `path`, `component`, `icon`, `appicon`, `sort`, `visible`, `redirect`, `runui`, `runapp`, `gmt_create`, `gmt_modified`, `oldid`)
VALUES
(1012214, UNHEX('E8A1A5E8B4A7E5BBBAE8AEAE'), 2, NULL, '/amazon/sales/replenish', 'amazon/sales/replenish/index', 'SalesReport', '', 321, 1, '', b'1', NULL, NOW(), NOW(), NULL);

-- 角色授权：菜单按 t_sys_role_menu + t_user_role 过滤，需绑角色才可见。授权给全部已有角色，幂等。
INSERT IGNORE INTO `t_sys_role_menu` (`role_id`,`menu_id`)
SELECT DISTINCT rm.role_id, 1012214 FROM `t_sys_role_menu` rm WHERE rm.role_id IS NOT NULL;

-- 验证: SELECT id, name, parent_id, path, component FROM t_sys_menu WHERE id = 1012214;
