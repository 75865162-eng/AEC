-- 亚马逊广告批量调整中心：任务/文件/Sheet/明细/错误/执行/执行明细/审计/字段映射 共9张表。
-- 幂等：CREATE TABLE IF NOT EXISTS，仅增量建表，不改动/清空任何业务数据。
-- 命名规范：t_amz_adv_batch_* 前缀，主库 db_admin；纳入 migrate.sh checksum 增量迁移。
-- 设计要点：保留原始文件/来源/Sheet/Excel行号/Profile/Marketplace/Amazon对象ID/前后值/API响应/核验结果/操作人/时间。
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `t_amz_adv_batch_task` (
  `id`            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `task_name`     VARCHAR(200)  DEFAULT NULL COMMENT '任务名称',
  `profileid`     BIGINT UNSIGNED DEFAULT NULL COMMENT '广告档案(账户)',
  `marketplace`   VARCHAR(32)   DEFAULT NULL COMMENT '站点 marketplace',
  `campaign_type` VARCHAR(8)    NOT NULL DEFAULT 'sp' COMMENT '广告类型 sp(一期)/sb/sd(扩展)',
  `uploader`      VARCHAR(64)   DEFAULT NULL COMMENT '上传人user id',
  `upload_time`   DATETIME      DEFAULT NULL COMMENT '上传时间',
  `file_count`    INT           DEFAULT 0 COMMENT '文件数量',
  `sheet_count`   INT           DEFAULT 0 COMMENT 'Sheet数量',
  `total_rows`    INT           DEFAULT 0 COMMENT '总数据行数',
  `valid_rows`    INT           DEFAULT 0 COMMENT '有效修改数量',
  `error_rows`    INT           DEFAULT 0 COMMENT '异常数量',
  `success_rows`  INT           DEFAULT 0 COMMENT '执行成功数量',
  `failed_rows`   INT           DEFAULT 0 COMMENT '执行失败数量',
  `verify_status` VARCHAR(20)   DEFAULT 'VERIFY_PENDING' COMMENT '核验状态 VERIFIED/FAILED/VERIFY_PENDING/VERIFY_MISMATCH/UNKNOWN',
  `task_status`   VARCHAR(20)   NOT NULL DEFAULT 'PREVIEW' COMMENT 'PREVIEW/RUNNING/DONE/CANCELLED/PARTIAL',
  `confirmer`     VARCHAR(64)   DEFAULT NULL COMMENT '确认人user id',
  `confirm_time`  DATETIME      DEFAULT NULL COMMENT '确认时间',
  `create_time`   DATETIME      NOT NULL,
  `update_time`   DATETIME      DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_task_status` (`task_status`),
  KEY `idx_task_profile` (`profileid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

CREATE TABLE IF NOT EXISTS `t_amz_adv_batch_file` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `task_id`      BIGINT UNSIGNED NOT NULL,
  `file_name`    VARCHAR(255)  DEFAULT NULL COMMENT '原始文件名',
  `source`       VARCHAR(32)   DEFAULT 'UPLOAD' COMMENT '来源 UPLOAD/FOLDER/ZIP',
  `archive_name` VARCHAR(255)  DEFAULT NULL COMMENT '所属压缩包名(ZIP内文件)',
  `store_path`   VARCHAR(500)  DEFAULT NULL COMMENT '存储路径',
  `file_size`    BIGINT        DEFAULT 0 COMMENT '字节大小',
  `file_type`    VARCHAR(16)   DEFAULT NULL COMMENT 'xlsx/xls/csv',
  `create_time`  DATETIME      NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_file_task` (`task_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

CREATE TABLE IF NOT EXISTS `t_amz_adv_batch_sheet` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `task_id`      BIGINT UNSIGNED NOT NULL,
  `file_id`      BIGINT UNSIGNED NOT NULL,
  `sheet_name`   VARCHAR(200)  DEFAULT NULL COMMENT 'Sheet名称',
  `row_count`    INT           DEFAULT 0 COMMENT '数据行数',
  `header_map`   TEXT          DEFAULT NULL COMMENT '表头映射快照JSON(中英文->标准字段)',
  `create_time`  DATETIME      NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_sheet_task` (`task_id`),
  KEY `idx_sheet_file` (`file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

CREATE TABLE IF NOT EXISTS `t_amz_adv_batch_item` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `task_id`        BIGINT UNSIGNED NOT NULL,
  `file_id`        BIGINT UNSIGNED DEFAULT NULL,
  `sheet_id`       BIGINT UNSIGNED DEFAULT NULL,
  `file_name`      VARCHAR(255)  DEFAULT NULL,
  `sheet_name`     VARCHAR(200)  DEFAULT NULL,
  `row_no`         INT           DEFAULT NULL COMMENT '原始Excel行号',
  `profileid`      BIGINT UNSIGNED DEFAULT NULL,
  `marketplace`    VARCHAR(32)   DEFAULT NULL,
  `entity_type`    VARCHAR(20)   DEFAULT NULL COMMENT 'CAMPAIGN/ADGROUP/KEYWORD',
  `campaign_id`    VARCHAR(64)   DEFAULT NULL COMMENT '固化Amazon对象ID(匹配后不可再模糊)',
  `adgroup_id`     VARCHAR(64)   DEFAULT NULL,
  `keyword_id`     VARCHAR(64)   DEFAULT NULL,
  `campaign_name`  VARCHAR(200)  DEFAULT NULL,
  `adgroup_name`   VARCHAR(200)  DEFAULT NULL,
  `keyword_text`   VARCHAR(200)  DEFAULT NULL,
  `match_type`     VARCHAR(16)   DEFAULT NULL COMMENT 'BROAD/PHRASE/EXACT',
  `target_id`      VARCHAR(64)   DEFAULT NULL COMMENT '商品投放TargetID(扩展)',
  `operation`      VARCHAR(16)   DEFAULT 'UPDATE' COMMENT '操作类型 一期仅UPDATE',
  `state_before`   VARCHAR(20)   DEFAULT NULL COMMENT '当前状态',
  `state_target`   VARCHAR(20)   DEFAULT NULL COMMENT '目标状态 enabled/paused(禁archived)',
  `bid_before`     DECIMAL(18,4) DEFAULT NULL COMMENT '当前竞价',
  `bid_target`     DECIMAL(18,4) DEFAULT NULL COMMENT '目标竞价',
  `budget_before`  DECIMAL(18,4) DEFAULT NULL COMMENT '当前预算',
  `budget_target`  DECIMAL(18,4) DEFAULT NULL COMMENT '目标预算',
  `defaultbid_before` DECIMAL(18,4) DEFAULT NULL,
  `defaultbid_target` DECIMAL(18,4) DEFAULT NULL,
  `target_fields`  VARCHAR(255)  DEFAULT NULL COMMENT '修改内容摘要 如 state,bid',
  `target_field`   VARCHAR(32)   DEFAULT NULL COMMENT '本次修改的目标字段(单数)',
  `target_value`   VARCHAR(64)   DEFAULT NULL COMMENT '本次修改的目标值',
  `match_status`   VARCHAR(20)   DEFAULT 'PENDING' COMMENT 'PENDING/MATCHED/NOT_FOUND/AMBIGUOUS',
  `valid_status`   VARCHAR(20)   DEFAULT 'PENDING' COMMENT 'PENDING/VALID/INVALID',
  `selected`       TINYINT       DEFAULT 1 COMMENT '是否勾选执行',
  `exec_status`    VARCHAR(20)   DEFAULT 'PENDING' COMMENT 'PENDING/SUCCESS/FAILED/SKIPPED',
  `exec_msg`       VARCHAR(500)  DEFAULT NULL COMMENT '执行结果/错误原因',
  `verify_status`  VARCHAR(20)   DEFAULT 'VERIFY_PENDING' COMMENT 'VERIFIED/FAILED/VERIFY_PENDING/VERIFY_MISMATCH/UNKNOWN',
  `create_time`    DATETIME      NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_item_task` (`task_id`),
  KEY `idx_item_status` (`exec_status`),
  KEY `idx_item_verify` (`verify_status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

CREATE TABLE IF NOT EXISTS `t_amz_adv_batch_item_error` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `task_id`     BIGINT UNSIGNED NOT NULL,
  `item_id`     BIGINT UNSIGNED NOT NULL,
  `error_type`  VARCHAR(32)  DEFAULT NULL COMMENT 'NOT_FOUND/AMBIGUOUS/INVALID_FIELD/INVALID_VALUE/DUP_KEYWORD/等',
  `error_msg`   VARCHAR(500) DEFAULT NULL COMMENT '异常原因',
  `create_time` DATETIME     NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_err_task` (`task_id`),
  KEY `idx_err_item` (`item_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

CREATE TABLE IF NOT EXISTS `t_amz_adv_batch_execution` (
  `id`             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `task_id`        BIGINT UNSIGNED NOT NULL,
  `batch_no`       VARCHAR(64)  DEFAULT NULL COMMENT '不可重复执行批次ID',
  `executor`       VARCHAR(64)  DEFAULT NULL COMMENT '执行人user id',
  `exec_time`      DATETIME     DEFAULT NULL,
  `auth_checked`   TINYINT      DEFAULT 0 COMMENT '执行前已复核授权',
  `total`          INT          DEFAULT 0,
  `success`        INT          DEFAULT 0,
  `failed`         INT          DEFAULT 0,
  `exec_status`    VARCHAR(20)  DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/DONE/PARTIAL/CANCELLED',
  `create_time`    DATETIME     NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_exec_batch` (`batch_no`),
  KEY `idx_exec_task` (`task_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

CREATE TABLE IF NOT EXISTS `t_amz_adv_batch_execution_detail` (
  `id`           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `exec_id`      BIGINT UNSIGNED NOT NULL,
  `task_id`      BIGINT UNSIGNED NOT NULL,
  `item_id`      BIGINT UNSIGNED NOT NULL,
  `request_json` TEXT         DEFAULT NULL COMMENT '发往Amazon的请求',
  `response_json`TEXT         DEFAULT NULL COMMENT 'Amazon API响应',
  `exec_status`  VARCHAR(20)  DEFAULT 'PENDING' COMMENT 'PENDING/SUCCESS/FAILED/TIMEOUT',
  `error_msg`    VARCHAR(500) DEFAULT NULL,
  `retry_count`  INT          DEFAULT 0 COMMENT '重试次数',
  `create_time`  DATETIME     NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_detail_exec` (`exec_id`),
  KEY `idx_detail_item` (`item_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

CREATE TABLE IF NOT EXISTS `t_amz_adv_batch_audit_log` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `task_id`     BIGINT UNSIGNED DEFAULT NULL,
  `action`      VARCHAR(40)  DEFAULT NULL COMMENT 'UPLOAD/PREVIEW/CONFIRM/EXECUTE/VERIFY/RETRY/CANCEL/EXPORT',
  `operator`    VARCHAR(64)  DEFAULT NULL COMMENT '操作人user id',
  `detail`      TEXT         DEFAULT NULL COMMENT '操作详情(前后值等)',
  `ip`          VARCHAR(64)  DEFAULT NULL,
  `create_time` DATETIME     NOT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_audit_task` (`task_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

CREATE TABLE IF NOT EXISTS `t_amz_adv_batch_field_mapping` (
  `id`          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `map_name`    VARCHAR(100) DEFAULT NULL COMMENT '映射方案名称',
  `owner`       VARCHAR(64)  DEFAULT NULL COMMENT '创建人user id',
  `header_map`  TEXT         DEFAULT NULL COMMENT '表头->标准字段映射JSON',
  `use_count`   INT          DEFAULT 0 COMMENT '复用次数',
  `create_time` DATETIME     NOT NULL,
  `update_time` DATETIME     DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_map_owner` (`owner`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;
