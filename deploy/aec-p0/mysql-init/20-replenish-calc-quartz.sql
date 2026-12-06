-- 补货建议-定时计算任务：新增一条 AEC-SYNC quartz 任务，每日 8:10 遍历全部授权店铺计算补货建议。
-- 背景：补货建议计算结果表 t_replenish_result 由 /amazon/api/v1/replenish/calculateByShop 灌数，
--       页面查询不实时算，需定时任务驱动；shopid 留空 = 遍历所有授权店铺。
-- 口径：照抄生产 AEC-SYNC-* 任务格式（纯 HTTP path 调用，127.0.0.1:8080 反代，target='#'）。
-- 幂等：按 name 判重（NOT EXISTS），重复执行不新增。
-- id 说明：脚本19 已占用 280/281，故本任务用 282；执行前请核对生产 max(id)，若已超过则改为 max+1。
-- 防乱码：description 中文用 UNHEX(utf8) 写入，避免连接字符集导致二次编码。
SET NAMES utf8mb4;

INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 282, 'AEC-SYNC-REPLENISH-CALC', 'aec-sync', '#', 5,
       UNHEX('E8A1A5E8B4A7E5BBBAE8AEAEE8AEA1E7AE972DE6AF8FE5A4A938E782B9313028E585A8E5BA97E993BA29'),
       '0 10 8 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/replenish/calculateByShop', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-REPLENISH-CALC');
