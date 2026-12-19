-- P1 需求预测切换 P0 加权日均唯一基数 + 隐藏重定向 /home 的不可达菜单 + 父ASIN关系定时回填
-- 1) db_amazon.product_demand_forecasts 增加 avg_sales（P0 加权日均唯一基数，旧行保持 NULL 不补零）
--    与 data_enough（P0 数据充足标记；表已存在该列，这里幂等补齐）。
-- 2) 隐藏 61 个挂在不可见父菜单下、动态路由未注册导致前端重定向 /home 的页面菜单：
--    先整表备份到 db_admin.t_sys_menu_bak_hide_home_20261218（仅首次），再 visible=0。
--    执行后需清理 Redis 菜单路由缓存（cacheNames=system，key=user.id）让前端动态路由立即生效。
-- 3) 新增 Quartz 每日 04:10 任务：从亚马逊 Catalog API 拉回父子ASIN关系并回填 t_product_info
--    （parentAsin/parentMarketplace/isparent；幂等按 ASIN 20 个/批，批间节流 600ms）。
-- 幂等：MySQL 8 无 ADD COLUMN IF NOT EXISTS，用 information_schema 预检 + 动态 SQL；
--       菜单备份表 INSERT IGNORE；Quartz 按 name 判重，id 取 MAX(id)+1。
SET NAMES utf8mb4;

-- 1) avg_sales 列
SET @c_avg = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='product_demand_forecasts' AND COLUMN_NAME='avg_sales');
SET @ddl_avg = IF(@c_avg=0,
  'ALTER TABLE db_amazon.product_demand_forecasts ADD COLUMN `avg_sales` DECIMAL(12,2) NULL COMMENT ''P0加权日均(店铺日销公式)唯一预测基数'' AFTER sales_month',
  'SELECT 1');
PREPARE s FROM @ddl_avg; EXECUTE s; DEALLOCATE PREPARE s;

-- 1b) data_enough 列（已存在则跳过）
SET @c_de = (SELECT COUNT(*) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA='db_amazon' AND TABLE_NAME='product_demand_forecasts' AND COLUMN_NAME='data_enough');
SET @ddl_de = IF(@c_de=0,
  'ALTER TABLE db_amazon.product_demand_forecasts ADD COLUMN `data_enough` TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''P0数据是否充足''',
  'SELECT 1');
PREPARE s FROM @ddl_de; EXECUTE s; DEALLOCATE PREPARE s;

-- 2) 隐藏不可达页面菜单（61 个）
CREATE TABLE IF NOT EXISTS db_admin.t_sys_menu_bak_hide_home_20261218 LIKE db_admin.t_sys_menu;

INSERT IGNORE INTO db_admin.t_sys_menu_bak_hide_home_20261218
SELECT * FROM db_admin.t_sys_menu WHERE id IN (
  7,23,27,31,32,33,34,44,46,52,53,57,62,70,73,76,78,80,89,91,93,96,107,141,142,202,215,219,
  236,237,238,271,361,781,961,1421,3001,4003,6103,6161,40001,40002,40011,44307,101215,
  1012151,1012152,1012153,1012156,1012175,1012176,1012177,1012178,1012180,1012181,1012183,
  1012184,1012185,1012186,1012190,1012196);

UPDATE db_admin.t_sys_menu SET visible = 0
WHERE visible = 1 AND id IN (
  7,23,27,31,32,33,34,44,46,52,53,57,62,70,73,76,78,80,89,91,93,96,107,141,142,202,215,219,
  236,237,238,271,361,781,961,1421,3001,4003,6103,6161,40001,40002,40011,44307,101215,
  1012151,1012152,1012153,1012156,1012175,1012176,1012177,1012178,1012180,1012181,1012183,
  1012184,1012185,1012186,1012190,1012196);

-- 3) 父ASIN关系每日回填任务
INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT COALESCE(MAX(`id`), 302) + 1, 'AEC-SYNC-PARENT-RELATIONS', 'aec-sync', '#', 5,
       UNHEX('e6af8fe697a5e4bb8ee4ba9ae9a9ace9808a20436174616c6f672041504920e68b89e59b9ee788b6e5ad904153494ee585b3e7b3bbe5b9b6e59b9ee5a1abe59586e59381e4b8bbe6a1a3'),
       '0 10 4 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/report/product/amzProductRefresh/refreshAllParentRelations', b'0', NOW()
FROM db_admin.t_sys_quartz_task
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-PARENT-RELATIONS');
