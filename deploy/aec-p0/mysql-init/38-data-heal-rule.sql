-- 数据自愈巡检：全局规则表 + 每日巡检调度（方案B，不动现有31个Quartz）
-- 背景：报表类数据有结算延迟（流量72h+），T+1拉到占位0被标记success后永久锁死，无自愈。
-- 设计：规则表驱动，巡检任务读规则→执行异常判定SQL→强制重拉端点→写审计日志。
--       加数据源只加一行规则，不改业务任务。幂等：CREATE TABLE IF NOT EXISTS + 按name/code存在则跳过。
-- 迁移通道：db_admin/db_ai 均可，全部用 db_amazon. / db_admin. 全限定名。
SET NAMES utf8mb4;

-- 1) 规则表（放 db_amazon，巡检服务同库直接读写）
CREATE TABLE IF NOT EXISTS db_amazon.t_sys_data_heal_rule (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `rule_code` varchar(64) NOT NULL COMMENT '规则编码',
  `rule_name` varchar(128) DEFAULT NULL COMMENT '规则名称',
  `source_type` varchar(32) DEFAULT 'REPORT' COMMENT '数据源类型 REPORT/SNAPSHOT',
  `check_sql` text NOT NULL COMMENT '异常判定SQL，返回含 byday 列的未就绪日期集合',
  `heal_endpoint` varchar(255) NOT NULL COMMENT '重拉端点path(相对网关)',
  `heal_method` varchar(8) DEFAULT 'GET' COMMENT 'GET/POST',
  `heal_param_tpl` varchar(255) DEFAULT NULL COMMENT '参数模板，{start}/{end}占位符',
  `delay_days` int NOT NULL DEFAULT 3 COMMENT '结算延迟天数，只处理byday<=today-delay_days',
  `lookback_days` int NOT NULL DEFAULT 14 COMMENT '每次巡检回看窗口天数',
  `max_runs_per_day` int NOT NULL DEFAULT 6 COMMENT '单规则每日重拉次数上限(防打爆配额)',
  `enabled` tinyint NOT NULL DEFAULT 0 COMMENT '1启用0停用',
  `last_run` datetime DEFAULT NULL COMMENT '上次巡检时间',
  `last_heal_dates` varchar(255) DEFAULT NULL COMMENT '上次重拉日期列表(审计)',
  `remark` varchar(512) DEFAULT NULL COMMENT '备注',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_rule_code` (`rule_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='数据自愈规则表';

-- 2) 审计日志表
CREATE TABLE IF NOT EXISTS db_amazon.t_sys_data_heal_log (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT COMMENT '主键',
  `rule_code` varchar(64) DEFAULT NULL COMMENT '规则编码',
  `byday` varchar(20) DEFAULT NULL COMMENT '数据日期',
  `action` varchar(16) DEFAULT NULL COMMENT 'DETECT/HEAL/SKIP/ERROR',
  `detail` varchar(1000) DEFAULT NULL COMMENT '详情',
  `optime` datetime DEFAULT NULL COMMENT '操作时间',
  PRIMARY KEY (`id`),
  KEY `idx_rule_code` (`rule_code`),
  KEY `idx_optime` (`optime`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='数据自愈审计日志';

-- 3) 种子规则1：流量 Sessions（日期级：某天订单数>0但流量合计=0 → 未结算占位）
SET @r1 = (SELECT COUNT(*) FROM db_amazon.t_sys_data_heal_rule WHERE rule_code='TRAFFIC_SESSION');
INSERT INTO db_amazon.t_sys_data_heal_rule
  (`rule_code`,`rule_name`,`source_type`,`check_sql`,`heal_endpoint`,`heal_method`,`heal_param_tpl`,`delay_days`,`lookback_days`,`max_runs_per_day`,`enabled`,`remark`)
SELECT 'TRAFFIC_SESSION','流量Sessions自愈(日期级)','REPORT',
  'SELECT DATE_FORMAT(byday,''%Y-%m-%d'') byday FROM db_amazon.t_amz_product_pageviews WHERE byday>=DATE_ADD(CURDATE(),INTERVAL -14 DAY) AND byday<=DATE_ADD(CURDATE(),INTERVAL -3 DAY) AND IFNULL(Units_Ordered,0)>0 GROUP BY byday HAVING SUM(IFNULL(Sessions,0))=0',
  '/amazon/api/v1/report/requestTrafficBackfill','GET','start={start}&end={end}',3,14,6,1,
  '订单数>0但流量=0的日期判为未结算占位，强制回填后经download/summary覆盖'
WHERE @r1=0;

-- 4) 种子规则2：订单金额（日期级：某天订单数>0但金额合计=0 → 未结算占位）
SET @r2 = (SELECT COUNT(*) FROM db_amazon.t_sys_data_heal_rule WHERE rule_code='ORDER_AMOUNT');
INSERT INTO db_amazon.t_sys_data_heal_rule
  (`rule_code`,`rule_name`,`source_type`,`check_sql`,`heal_endpoint`,`heal_method`,`heal_param_tpl`,`delay_days`,`lookback_days`,`max_runs_per_day`,`enabled`,`remark`)
SELECT 'ORDER_AMOUNT','订单金额自愈(日期级)','REPORT',
  'SELECT DATE_FORMAT(purchase_date,''%Y-%m-%d'') byday FROM db_amazon.t_orders_summary WHERE purchase_date>=DATE_ADD(CURDATE(),INTERVAL -14 DAY) AND purchase_date<=DATE_ADD(CURDATE(),INTERVAL -3 DAY) AND IFNULL(ordersum,0)>0 GROUP BY purchase_date HAVING SUM(IFNULL(orderprice,0))=0',
  '/amazon/api/v1/report/requestReportParam','GET','type=OrdersByOrderDateReport&start={start}&end={end}&ignore=true',3,14,6,0,
  '订单数>0但金额=0的日期判为未结算占位；端点为通用指定日期强制重拉，接入前需确认幂等，默认停用待验证'
WHERE @r2=0;

-- 5) 巡检调度：每日 8:30（在 7:50 summary 之后）
SET @task_exists = (SELECT COUNT(*) FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-DATA-HEAL');
SET @ins = IF(@task_exists=0,
  'INSERT INTO db_admin.t_sys_quartz_task (`id`,`name`,`fgroup`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`) VALUES (291,''AEC-SYNC-DATA-HEAL'',''aec-sync'',5,''数据自愈巡检(每日8:30)'',''0 30 8 * * ?'','''','''','''','''',''http://127.0.0.1:8080/amazon/api/v1/report/dataHeal/inspect'',b''0'',NOW())',
  'SELECT 1');
PREPARE st FROM @ins; EXECUTE st; DEALLOCATE PREPARE st;
