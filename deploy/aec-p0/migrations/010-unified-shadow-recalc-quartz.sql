-- D7 影子重算定时任务（受控手动执行，不随自动部署注册）
-- ============================================================
-- 用途：注册每日低峰调用利润重算 dryRun 的影子任务（只读、不写库、不自动决策）。
-- 冻结口径 D7：影子模式仅 dryRun——读取真实数据、运行新计算逻辑、记录结果与差异，
--   不修改现有业务数据、不覆盖旧结果、不自动生成经营操作。
-- 端点：GET /amazon/api/v1/profit/v2/recalculate-shadow（强制 dryRun=true，只算不写）。
--   调度框架 SchedulerApiUtil 用 HTTP GET 调用 path，故用专用只读影子端点（recalculate 本体是 POST，GET 会 405）。
-- 为什么放在 migrations/ 而非 mysql-init/：mysql-init 由部署自动执行；本任务属受控变更，
--   需在人工核对生产 max(id) 与内存/并发窗口后，手动执行本脚本，故不进自动部署链路。
-- 执行前必做：
--   1) SELECT MAX(id) FROM db_admin.t_sys_quartz_task; 确认 id 未被占用（脚本用 294，若冲突改为 max+1）。
--   2) 确认 admin 服务健康、内存充足。执行后需重启 admin 触发 refreshTask() 才加载新任务。
-- 幂等：按 name 判重（NOT EXISTS），重复执行不新增。
-- 编码：description 用 ASCII 纯英文，彻底规避连接字符集导致的中文乱码/执行失败。
-- 长度：description 为 varchar(50)，必须 <=50 字符（历史失败根因：原 78 字符触发 ERROR 1406 Data too long）。
SET NAMES utf8mb4;

INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 294, 'AEC-SHADOW-UNIFIED-RECALC', 'aec-sync', '#', 3,
       'Shadow recalc dryRun only 0330 daily no writes',
       '0 30 3 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/profit/v2/recalculate-shadow', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SHADOW-UNIFIED-RECALC');

-- 校验：执行后应查询到 1 行
-- SELECT id,name,cron,path FROM db_admin.t_sys_quartz_task WHERE name='AEC-SHADOW-UNIFIED-RECALC';
