-- 回滚：P4 每日影子决策定时任务
-- 撤销 013-p4-agent-daily-shadow-quartz.sql 注册的 Quartz 任务。
-- 只删除任务调度，不触碰任何业务数据/决策记录/证据表。
-- 执行后重启 admin 触发 refreshTask() 使移除生效。
SET NAMES utf8mb4;

DELETE FROM db_admin.t_sys_quartz_task
WHERE name='AEC-SHADOW-P4-AGENT-DAILY';

-- 校验：执行后应查询到 0 行
-- SELECT COUNT(*) FROM db_admin.t_sys_quartz_task WHERE name='AEC-SHADOW-P4-AGENT-DAILY';
