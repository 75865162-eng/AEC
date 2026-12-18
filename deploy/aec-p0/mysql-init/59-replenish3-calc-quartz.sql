-- 智能补货三场景定时重算任务（P3）：每日 8:40，在补货主表 P0(8:10) 与需求预测 P1(8:25) 之后。
-- 背景：product_replenish_scenarios 只有前端页面/POST 接口能重算，无任何 Quartz 调度；
--       线上实测 2026-12-18 06:09 手工重算后，08:10 主表新增的 153 个 SKU 在场景表中仍停留
--       在 12-17 21:01，页面 Tab1（补货建议）读到的是过期结果。
-- 端点：GET /amazon/api/v1/replenish3/recalculate-scheduled（强制 dryRun=false 写库），
--       专供调度框架 SchedulerApiUtil 的 HTTP GET 调用（页面写库入口是 POST，GET 会 405）。
-- 顺序：AEC-SYNC-REPLENISH-CALC(8:10) → AEC-SYNC-FORECAST-RECALC(8:25) → 本任务(8:40)。
-- 幂等：按 name 判重（NOT EXISTS），重复执行不新增；id 取当前 max(id)+1 避免冲突。
SET NAMES utf8mb4;

SET @rid := (SELECT IFNULL(MAX(id), 0) + 1 FROM db_admin.t_sys_quartz_task);
INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT @rid, 'AEC-SYNC-REPLENISH3-CALC', 'aec-sync', '#', 5,
       '智能补货三场景定时重算-每日8:40(主表8:10/预测8:25之后)',
       '0 40 8 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/replenish3/recalculate-scheduled', b'0', NOW()
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name = 'AEC-SYNC-REPLENISH3-CALC');
