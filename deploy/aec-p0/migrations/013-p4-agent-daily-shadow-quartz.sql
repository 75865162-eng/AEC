-- P4 每日影子决策定时任务（受控手动执行，不随自动部署注册）
-- ============================================================
-- 用途：注册每日低峰调用 P4 Agent 影子决策编排的任务（只读、不写库、不自动决策）。
-- 规则 P4-1：每日定时 Agent 任务稳定、防重复、失败重试。
--   - 稳定/失败重试：由 QuartzTaskFactory 分布式锁 + SchedulerApiUtil 调度重试保证。
--   - 防重复：影子决策 decisionId=MD5(sku|market|period|ruleVersion) 恒定；
--     writeRecord/writeEvidence 用 upsert 按 decisionId 幂等（注：本任务 dryRun=true，
--     只产出统计不落库，重复执行同一天亦不产生重复记录）。
-- 冻结口径：影子模式仅 dryRun——读取真实数据、运行 P4 五级优先级+冲突引擎、返回结果，
--   不修改任何业务数据、不覆盖旧结果、不自动生成经营操作。
-- 端点：GET /amazon/api/v1/agent/daily-shadow（强制 dryRun=true，只算不写）。
--   调度框架 SchedulerApiUtil 用 HTTP GET 调用 path，故用 GET 只读端点
--   （daily 本体是 POST，GET 会 405）；与 D7 recalculate-shadow 同一模式。
-- 为什么放在 migrations/ 而非 mysql-init/：mysql-init 由部署自动执行；本任务属受控变更，
--   需在人工核对生产 max(id) 与内存/并发窗口后手动执行，故不进自动部署链路。
-- 执行前必做：
--   1) SELECT MAX(id) FROM db_admin.t_sys_quartz_task; 确认 id 未被占用（脚本用 295，冲突改 max+1）。
--   2) 确认 admin 服务健康、内存充足。执行后需重启 admin 触发 refreshTask() 才加载新任务。
-- 时段：每日 04:10，错开 010 利润影子重算(03:30)与补货计算任务。
-- 幂等：按 name 判重（NOT EXISTS），重复执行不新增。
-- 编码：description 用 ASCII 纯英文，规避连接字符集导致乱码/执行失败。
-- 长度：description 为 varchar(50)，必须 <=50 字符。
-- 回滚：执行 rollback-013-p4-agent-daily-shadow-quartz.sql。
SET NAMES utf8mb4;

INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 295, 'AEC-SHADOW-P4-AGENT-DAILY', 'aec-sync', '#', 3,
       'P4 agent shadow daily dryRun 0410 no writes',
       '0 10 4 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/agent/daily-shadow', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SHADOW-P4-AGENT-DAILY');

-- 校验：执行后应查询到 1 行
-- SELECT id,name,cron,path FROM db_admin.t_sys_quartz_task WHERE name='AEC-SHADOW-P4-AGENT-DAILY';
