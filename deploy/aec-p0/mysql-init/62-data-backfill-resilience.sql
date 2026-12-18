-- 数据补录/防漏跑机制加固（2026-12-18）
-- 背景：12-18 凌晨 admin 因合并丢组件崩溃约 1.5 小时，05:00-05:50 的 T+1 报表请求任务全部漏跑，
-- 且没有任何补跑；同时 Nacos aec-amazon 数据源 URL 的 allowMultiQueries=true 被配置轮换误删，
-- 导致订单报表下载入库时多语句 SQL 报语法错误、record 却被标 success，补录全静默丢失。
-- 本迁移（配合代码改动）：
--   1) 数据自愈巡检由每天 1 次改为每 2 小时，及时补齐订单/流量缺口；
--   2) 利润事实层重建由每天 03:20（早于 05:00 T+1 抓取）改为每 4 小时，T+1 数据落库后自动生效；
--   3) 新增 ORDER_DAY_MISSING 规则：某日已有广告费事实但无订单事实 → 自动按日强制重拉订单报表。
SET NAMES utf8mb4;

UPDATE db_admin.t_sys_quartz_task
SET cron = '0 30 */2 * * ?',
    description = '数据自愈巡检(每2小时，补订单/流量缺口)'
WHERE name = 'AEC-SYNC-DATA-HEAL';

UPDATE db_admin.t_sys_quartz_task
SET cron = '0 20 3,7,11,15,19,23 * * ?',
    description = '利润事实层重建(每4小时，覆盖T+1数据落库后)'
WHERE name = 'AEC-PROFIT-FACT-REBUILD';

SET @r = (SELECT COUNT(*) FROM db_amazon.t_sys_data_heal_rule WHERE rule_code = 'ORDER_DAY_MISSING');
INSERT INTO db_amazon.t_sys_data_heal_rule
  (`rule_code`, `rule_name`, `source_type`, `check_sql`, `heal_endpoint`, `heal_method`, `heal_param_tpl`,
   `delay_days`, `lookback_days`, `max_runs_per_day`, `enabled`, `remark`)
SELECT 'ORDER_DAY_MISSING',
       '订单缺失日自愈(T-1有广告费/流量但无订单事实)',
       'REPORT',
       'SELECT DATE_FORMAT(d.stat_date,''%Y-%m-%d'') byday FROM db_amazon.fact_metric_daily d WHERE d.stat_date >= DATE_SUB(CURDATE(), INTERVAL 10 DAY) AND d.stat_date <= DATE_SUB(CURDATE(), INTERVAL 1 DAY) AND d.metric = ''adTotalCost'' AND NOT EXISTS (SELECT 1 FROM db_amazon.fact_order_item f WHERE f.stat_date = d.stat_date) GROUP BY d.stat_date',
       '/amazon/api/v1/report/requestReportParam',
       'GET',
       'type=OrdersByOrderDateReport&start={start}&end={end}&ignore=true',
       0, 10, 4, 1,
       '有广告费事实却无订单事实的日期判为订单报表漏拉/入库失败；每次巡检只补最早一天（SP-API createReport 约60秒/次限流），补回后由每4小时利润重建自动入账'
WHERE @r = 0;
