-- 产品分析宽表-库龄/建议补货自动同步：新增两条报表申请 quartz 任务。
-- 背景：宽表(ProductInfoMapper.analysisWideList)的库龄列取 t_amz_rpt_inventory_age、
--       建议补货列取 t_amz_inventory_planning；两表生产均 0 行，因从未配置报表申请任务。
-- 能力：系统已有完整链路——报告类型(code=GET_FBA_INVENTORY_AGED_DATA / GET_FBA_INVENTORY_PLANNING_DATA)、
--       Service(reportAmzInventoryAgeService / reportAmzInventoryPlanningService) 申请+解析TSV写库；
--       findByTypeCode 兼容 ename(InventoryAge / InventoryPlanning)；现有 REPORT-REFRESH/PROCESS 任务负责拉报告与处理。
-- 口径：照抄生产 AEC-SYNC-* 任务格式（纯 HTTP path 调用，127.0.0.1:8080 反代，target='#'）。
-- 幂等：按 name 判重（NOT EXISTS），重复执行不新增；id 280/281 为当前 max(279) 之后的空闲号。
-- 防乱码：description 中文用 UNHEX(utf8) 写入，避免连接字符集导致二次编码。
SET NAMES utf8mb4;

INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 280, 'AEC-SYNC-REQ-INVAGE', 'aec-sync', '#', 5,
       UNHEX('E5BA93E9BE84E68AA5E8A1A8E695B0E68DAEE68B89E58F96E6AF8FE697A5'),
       '0 3 5 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/report/requestReport/InventoryAge', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-REQ-INVAGE');

INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 281, 'AEC-SYNC-REQ-INVPLAN', 'aec-sync', '#', 5,
       UNHEX('E5BBBAE8AEAEE8A1A5E8B4A7E695B0E68DAEE68B89E58F96E6AF8FE697A5'),
       '0 8 5 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/report/requestReport/InventoryPlanning', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-REQ-INVPLAN');
