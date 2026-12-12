-- D7 影子重算定时任务：每日低峰调用利润重算 dryRun（只读、不写库、不自动决策）。
-- 冻结口径 D7：影子模式仅 dryRun——读取真实数据、运行新计算逻辑、记录结果与差异，
--   不修改现有业务数据、不覆盖旧结果、不自动生成经营操作。
-- 端点：/amazon/api/v1/profit/v2/recalculate?dryRun=true（默认 dryRun=true，只算不写）。
-- 幂等：按 name 判重（NOT EXISTS），重复执行不新增。
-- id 说明：截至 2026-12-12 生产 t_sys_quartz_task max(id)=292，本任务用 293；
--   注册前请先核对生产 SELECT MAX(id) FROM db_admin.t_sys_quartz_task，若已超过则改为 max+1。
-- 受控执行：本脚本为能力就绪脚本，注册后需 admin 服务重启 refreshTask() 才加载；
--   在并发部署/内存紧张窗口，先不执行注册，待生产稳定后受控执行。
-- 防乱码：description 中文用 UNHEX(utf8) 写入。
SET NAMES utf8mb4;

INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 293, 'AEC-SHADOW-UNIFIED-RECALC', 'aec-sync', '#', 3,
       UNHEX('E7BB9FED00E5B880E8AEA1E9950FE5908DE695B0E5E4F8BE7BA7BCF4E8AE1A1E79AE993BA29'), -- 统一计算-影子重算(dryRun)，每日03:30低峰，只算不写不自动决策
       '0 30 3 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/profit/v2/recalculate?dryRun=true', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SHADOW-UNIFIED-RECALC');
