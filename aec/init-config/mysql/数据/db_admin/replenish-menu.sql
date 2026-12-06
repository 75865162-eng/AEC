-- ============================================
-- 补货建议 菜单SQL
-- 说明: 在"销售/listing"分组(parentid=2)下新增"补货建议"页面
--       与 销售报表(39)/销售计划(106)/销量详情(114) 并列
-- 视图路径对应: src/views/amazon/sales/replenish/index.vue
-- 执行方式: 在 db_admin 数据库中执行
-- 幂等: 使用 ON DUPLICATE KEY UPDATE，重复执行不产生重复菜单
-- ============================================

INSERT INTO `t_sys_menu`
(`id`, `name`, `parent_id`, `apppath`, `path`, `component`, `icon`, `appicon`, `sort`, `visible`, `redirect`, `runui`, `runapp`, `gmt_create`, `gmt_modified`, `oldid`)
VALUES
(1012211, '补货建议', 2, NULL, '/amazon/sales/replenish', 'amazon/sales/replenish/index', 'SalesReport', '', 321, 1, '', b'1', NULL, NOW(), NOW(), NULL)
ON DUPLICATE KEY UPDATE
  `name` = '补货建议',
  `parent_id` = 2,
  `apppath` = NULL,
  `path` = '/amazon/sales/replenish',
  `component` = 'amazon/sales/replenish/index',
  `icon` = 'SalesReport',
  `sort` = 321,
  `visible` = 1,
  `redirect` = '',
  `runui` = b'1',
  `gmt_modified` = NOW();

-- 验证: SELECT id, name, parent_id, path, component FROM t_sys_menu WHERE id = 1012211;
