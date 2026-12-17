-- 当日销量定时采集任务：每日 8:05 直调 /amazon/api/v1/report/dataAnalysis。
-- 背景：sales_today 的采集逻辑在 dataAnalysis()→selectByAuth()（已改为取实时订单明细表 t_amz_order_item）。
--       但既有 AEC-SYNC-SUMMARY-ORDER(30min) 调的是 /report/summaryOrderReport，它依赖 T+1 报表待处理数据；
--       无新报表时 hasData=false，不会执行 dataAnalysis()，导致新SQL采集逻辑永远不被定时触发。
-- 故新增本任务直接调 /report/dataAnalysis，确保每日实时销量采集入 t_product_in_order。
-- 编排顺序：本任务(8:05) → AEC-SYNC-REPLENISH-CALC(8:10) → AEC-SYNC-FORECAST-RECALC(8:25)。
-- 幂等：按 name 判重；id=299（当前生产 max(id)=298）；防乱码用 UNHEX(utf8)。
SET NAMES utf8mb4;

INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 299, 'AEC-SYNC-SALES-TODAY-COLLECT', 'aec-sync', '#', 5,
       UNHEX('e5bd93e697a5e99480e9878fe98787e99b862de5ae9ee697b6e6988ee7bb862de6af8fe697a5383a3035'),
       '0 5 8 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/report/dataAnalysis', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-SALES-TODAY-COLLECT');
