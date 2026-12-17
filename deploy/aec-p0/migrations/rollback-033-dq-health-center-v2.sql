-- 回滚 DHC Phase0（033 / mysql-init 57）
-- 说明：不删除扫描记录表（数据审计留痕），仅回退定时任务与新增列。
SET NAMES utf8mb4;

-- 1) 任务 297 path 还原（原 POST 端点，历史行为）
UPDATE db_admin.t_sys_quartz_task
   SET path = 'http://127.0.0.1:8080/amazon/api/v1/dq/sync-chain/refresh'
 WHERE name = 'AEC-DQ-SYNCCHAIN-DAILY';

-- 2) 移除看门狗任务
DELETE FROM db_admin.t_sys_quartz_task WHERE name = 'AEC-DQ-WATCHDOG';

SELECT '=== DHC Phase0 rollback done (tables/columns kept for audit) ===' AS result;
