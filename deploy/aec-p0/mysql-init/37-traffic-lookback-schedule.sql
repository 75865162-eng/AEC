-- 流量报表回看调度：根治产品分析 Sessions/PV 全 0
-- 背景：亚马逊 GET_SALES_AND_TRAFFIC_REPORT 的流量指标(Sessions/PageViews/BuyBox)有 72h+ 结算延迟，
--       现有每日 5:35 的 T+1 拉取拿到未结算占位 0 值，11-30 起宽表近7天窗口全落零区。
-- 修复：每天回看重拉 T-3/T-7 已结算日期，经 refresh/process/download/summary 链路用真实值覆盖占位 0。
-- 幂等：按 name 存在则跳过；经 db_admin/db_ai 连接执行，用 db_admin. 全限定名，对其他库无害。
SET NAMES utf8mb4;

SET @task_exists = (SELECT COUNT(*) FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-REQ-TRAFFIC-LOOKBACK');
SET @ins = IF(@task_exists=0,
  'INSERT INTO db_admin.t_sys_quartz_task (`id`,`name`,`fgroup`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`) VALUES (290,''AEC-SYNC-REQ-TRAFFIC-LOOKBACK'',''aec-sync'',5,''流量报表回看(T-3/T-7重拉已结算数据)'',''0 50 5 * * ?'','''','''','''','''',''http://127.0.0.1:8080/amazon/api/v1/report/requestTrafficLookback'',b''0'',NOW())',
  'SELECT 1');
PREPARE st FROM @ins; EXECUTE st; DEALLOCATE PREPARE st;
