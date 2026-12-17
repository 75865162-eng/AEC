-- 需求预测定时重算任务：每日 8:25（补货主表 8:10 重算之后）重算 product_demand_forecasts。
-- 背景：诊断弹窗读 product_demand_forecasts（/strategy/forecasts），此前只有前端按钮(POST)能重算，
--       无任何 Quartz 定时重算；导致补货主表 sales_today/权重更新后诊断弹窗仍读到旧 NULL。
-- 端点：GET /amazon/api/v1/strategy/forecast/recalculate-scheduled（强制 dryRun=false 写库），
--       专供调度框架 SchedulerApiUtil 的 HTTP GET 调用（POST 端点会 405）。
-- 顺序：AEC-SYNC-REPLENISH-CALC(8:10) → 本任务(8:25) → 保证诊断读表晚于补货主表更新。
-- 幂等：按 name 判重（NOT EXISTS），重复执行不新增。
-- id：当前生产 max(id)=297，故用 298；防乱码用 UNHEX(utf8)。
SET NAMES utf8mb4;

INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 298, 'AEC-SYNC-FORECAST-RECALC', 'aec-sync', '#', 5,
       UNHEX('e99c80e6b182e9a284e6b58be5ae9ae697b6e9878de7ae972de8af8ae696ade5bcb9e7aa97e6bb9ae58aa8e69bb4e696b0'),
       '0 25 8 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/strategy/forecast/recalculate-scheduled', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-FORECAST-RECALC');
