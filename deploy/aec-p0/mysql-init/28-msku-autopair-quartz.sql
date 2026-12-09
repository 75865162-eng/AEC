-- ASIN 自动配对定时任务注册（幂等）
-- 任务每天 12:00 整执行，端点 /api/v1/report/product/productMskuAutoPair/run
-- 逻辑：按 ASIN=物料SKU 自动写 msku 配对（仅补空、幂等）
-- 图片、尺寸不在本任务处理，由用户在产品管理页面手动点「同步图片/尺寸」按钮
-- 幂等：按 name 判重，重复执行不会产生重复任务
INSERT INTO db_admin.t_sys_quartz_task
  (id, name, fgroup, target, priority, description, cron, server, bean, method, parameter, path, isdelete, createdate)
SELECT '285', 'AEC-SYNC-MSKU-AUTOPAIR', 'aec-sync', '#', 5,
       'ASIN自动配对-每天12点补msku',
       '0 0 12 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/report/product/productMskuAutoPair/run',
       0, NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name = 'AEC-SYNC-MSKU-AUTOPAIR');
