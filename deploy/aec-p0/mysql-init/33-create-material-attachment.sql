-- 补齐缺失的物料附件表 t_erp_material_attachment（db_erp）
-- 根因：物料附件功能（MaterialAttachment 实体/Mapper/Service/Controller + 前端 getAttachments）
--       在品牌替换提交 2473db4c 引入，但全仓 DDL（01-init / init-config 结构库 / 既有迁移）
--       从未建立该表，导致产品详情页调用 getAttachments 时报
--       Table 'db_erp.t_erp_material_attachment' doesn't exist。
-- 修复：幂等建表；字段与实体 @TableField / mapper resultMap 一一对应。
-- 幂等：CREATE TABLE IF NOT EXISTS，可在 db_admin / db_ai 两个迁移通道中重复执行。
--       使用 db_erp. 全限定名，确保无论迁移连接默认库为何都建在 db_erp。
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS db_erp.t_erp_material_attachment (
  `id` bigint unsigned NOT NULL COMMENT '附件ID',
  `materialid` bigint unsigned DEFAULT NULL COMMENT '物料ID',
  `shopid` bigint unsigned DEFAULT NULL COMMENT '公司/店铺ID',
  `fileid` bigint unsigned DEFAULT NULL COMMENT '文件ID(t_sys_tool_large_file.id)',
  `file_name` varchar(500) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '文件名称',
  `file_type` varchar(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '文件类型(MIME)',
  `file_path` varchar(1000) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '文件路径',
  `opttime` datetime DEFAULT NULL COMMENT '操作时间',
  PRIMARY KEY (`id`),
  KEY `idx_materialid` (`materialid`),
  KEY `idx_shopid` (`shopid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC COMMENT='物料附件表';
