-- 销售利润手册口径事实层：每日 03:20 全量幂等重建（fact_order_item/fact_fee_line/fact_metric_daily/对账12条）
-- 端点：GET /amazon/api/v1/profit/fact/rebuild-scheduled（调度框架用 HTTP GET 调用）
-- 说明：数据量 4 万订单行/2 万结算行，全量重建秒级且幂等；广告日表每日按 bydate 覆盖重写后重建自动吸收回改。
SET NAMES utf8mb4;

INSERT INTO db_admin.t_sys_quartz_task
  (`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 'AEC-PROFIT-FACT-REBUILD', 'aec-sync', '#', 5,
       '销售利润手册口径事实层每日重建(下单日stat_date+对账12条)',
       '0 20 3 * * ?', '', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/profit/fact/rebuild-scheduled', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-PROFIT-FACT-REBUILD');
