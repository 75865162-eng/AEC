-- 手工回滚 66：恢复 listing 分组调整前的 sort 值（不会自动执行）。
UPDATE `db_admin`.`t_sys_menu`
SET `sort` = CASE `path`
  WHEN '/amazon/sale/listing' THEN 312
  WHEN '/amazon/sale/priceadjust' THEN 313
  WHEN '/amazon/listing/analysis' THEN 314
  WHEN '/amazon/sales/report' THEN 315
  WHEN '/amazon/sales/details' THEN 316
  WHEN '/amazon/sales/forecast' THEN 317
  WHEN '/amazon/listing/catalog' THEN 318
  WHEN '/amazon/report/performance' THEN 319
  WHEN '/amazon/transparency/manager' THEN 320
  WHEN '/amazon/listing/analysisWide' THEN 321
  WHEN '/amazon/sales/replenish' THEN 321
  WHEN '/amazon/sales/replenish3' THEN 417
  ELSE `sort`
END
WHERE `parent_id` = 2
  AND `path` IN (
    '/amazon/sale/listing',
    '/amazon/sale/priceadjust',
    '/amazon/listing/analysis',
    '/amazon/sales/report',
    '/amazon/sales/details',
    '/amazon/sales/forecast',
    '/amazon/listing/catalog',
    '/amazon/report/performance',
    '/amazon/transparency/manager',
    '/amazon/listing/analysisWide',
    '/amazon/sales/replenish',
    '/amazon/sales/replenish3'
  );
