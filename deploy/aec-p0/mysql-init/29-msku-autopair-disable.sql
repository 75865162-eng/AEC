-- 取消 ASIN 自动配对定时任务（幂等）
-- 需求变更：配对改为手动，在产品管理页「同步图片」时按 ASIN 自动配对。
-- 本脚本把 AEC-SYNC-MSKU-AUTOPAIR 置为 isdelete=1，Quartz 启动只加载 isdelete=0，故不再调度。
-- 幂等：重复执行结果一致；不影响已执行的 28-msku-autopair-quartz.sql（checksum 不变）。
UPDATE db_admin.t_sys_quartz_task
   SET isdelete = 1
 WHERE name = 'AEC-SYNC-MSKU-AUTOPAIR' AND isdelete = 0;
