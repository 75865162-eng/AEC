-- 66 - 销售菜单 listing 分组入口顺序：销售利润、补货建议置顶，其余顺序保持不变。
-- 仅调整 t_sys_menu.sort；不增删菜单、不涉及权限。按 path 定位，兼容各环境 id 差异。
UPDATE `db_admin`.`t_sys_menu`
SET `sort` = CASE `path`
  WHEN '/amazon/listing/analysisWide' THEN 312
  WHEN '/amazon/sales/replenish' THEN 313
  WHEN '/amazon/sale/listing' THEN 314
  WHEN '/amazon/listing/analysis' THEN 315
  WHEN '/amazon/sales/report' THEN 316
  WHEN '/amazon/sales/details' THEN 317
  WHEN '/amazon/sales/forecast' THEN 318
  WHEN '/amazon/report/performance' THEN 319
  WHEN '/amazon/sale/priceadjust' THEN 320
  WHEN '/amazon/listing/catalog' THEN 321
  WHEN '/amazon/transparency/manager' THEN 322
  WHEN '/amazon/sales/replenish3' THEN 323
  ELSE `sort`
END
WHERE `parent_id` = 2
  AND `path` IN (
    '/amazon/listing/analysisWide',
    '/amazon/sales/replenish',
    '/amazon/sale/listing',
    '/amazon/listing/analysis',
    '/amazon/sales/report',
    '/amazon/sales/details',
    '/amazon/sales/forecast',
    '/amazon/report/performance',
    '/amazon/sale/priceadjust',
    '/amazon/listing/catalog',
    '/amazon/transparency/manager',
    '/amazon/sales/replenish3'
  );
