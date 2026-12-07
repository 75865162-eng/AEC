-- 产品分析宽表-Customer Feedback 评论洞察采集：话题落库表 + quartz 定时任务。
-- 背景：宽表(ProductInfoMapper.selectAnalysisWideList)评分列原取 t_product_in_review.starofrate/reviewnum
--       (生产 0 行且官方已无商品星级/评论数来源 PA-API 已退役)。按用户决策改为展示官方
--       Customer Feedback API 的话题洞察：主要负面话题 / 负面提及人数 / 负面星级影响。
-- 数据来源：Amazon SP-API Customer Feedback API v2024-06-01 getItemReviewTopics。
-- 口径：star_rating_impact 是"话题对星级的影响分"非商品星级；number_of_mentions 是话题提及人数非评论总数。
-- 覆盖：CF API 仅支持 7 站点(US/UK/DE/ES/JP/FR/IT)，其余站点无数据，前端显示 '-'。
-- 幂等：建表 IF NOT EXISTS；quartz 按 name 判重(NOT EXISTS)。
-- 防乱码：description 中文用 UNHEX(utf8) 写入，避免连接字符集导致二次编码。
SET NAMES utf8mb4;

-- 1. 话题落库表（与 数据库结构/db_amazon/t_product_in_review_topic.sql 一致）
CREATE TABLE IF NOT EXISTS db_amazon.t_product_in_review_topic (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `asin` char(15) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `marketplaceid` char(15) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  `topic` varchar(255) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin DEFAULT NULL COMMENT '话题(英文topic)',
  `sentiment` tinyint NOT NULL DEFAULT 0 COMMENT '0=正面positive 1=负面negative',
  `number_of_mentions` int unsigned DEFAULT NULL COMMENT '话题提及人数',
  `occurrence_percentage` decimal(10,2) DEFAULT NULL COMMENT '话题发生率(%)',
  `star_rating_impact` decimal(10,2) DEFAULT NULL COMMENT '话题对星级影响分(非商品星级)',
  `refreshtime` datetime DEFAULT NULL COMMENT '采集时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_asin_mp_topic_sentiment` (`asin`,`marketplaceid`,`topic`,`sentiment`),
  KEY `idx_asin_mp` (`asin`,`marketplaceid`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin ROW_FORMAT=DYNAMIC;

-- 2. 评论洞察话题采集 quartz 任务（每日 5:20 低频执行，纯 HTTP path 调用）
-- id 283 为当前 max(282, 补货任务已占282) 之后的空闲号；按 name 判重，重复执行不新增。
INSERT INTO db_admin.t_sys_quartz_task
  (`id`,`name`,`fgroup`,`target`,`priority`,`description`,`cron`,`server`,`bean`,`method`,`parameter`,`path`,`isdelete`,`createdate`)
SELECT 283, 'AEC-SYNC-CF-REVIEW-TOPIC', 'aec-sync', '#', 5,
       UNHEX('E8AF84E8AEBAE6B49EE5AF9FE8AF9DE9A298E98787E99B86'),
       '0 20 5 * * ?', '', '', '', '',
       'http://127.0.0.1:8080/amazon/api/v1/report/product/review/refreshAllTopics', b'0', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_quartz_task WHERE name='AEC-SYNC-CF-REVIEW-TOPIC');

-- 3. 产品分析宽表列配置：移除旧评分列，登记三项官方评论洞察列（findex 50/51/52），30日退货顺延至 53
DELETE FROM db_admin.t_sys_query_field WHERE fquery='advanalysiswide' AND ffield IN ('rating','reviewCount');
UPDATE db_admin.t_sys_query_field SET findex=53 WHERE fquery='advanalysiswide' AND ffield='returnCount' AND findex=52;

INSERT INTO db_admin.t_sys_query_field
  (`fquery`,`ffield`,`title`,`width`,`findex`,`sortable`,`formatter`,`createdate`)
SELECT 'advanalysiswide','majorNegativeTopic', UNHEX('E4B8BBE8A681E8B49FE99DA2E8AF9DE9A298'), '140', 50, NULL, NULL, NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_query_field WHERE fquery='advanalysiswide' AND ffield='majorNegativeTopic');

INSERT INTO db_admin.t_sys_query_field
  (`fquery`,`ffield`,`title`,`width`,`findex`,`sortable`,`formatter`,`createdate`)
SELECT 'advanalysiswide','negativeMentions', UNHEX('E8B49FE99DA2E68F90E58F8AE4BABAE695B0'), '110', 51, NULL, 'num', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_query_field WHERE fquery='advanalysiswide' AND ffield='negativeMentions');

INSERT INTO db_admin.t_sys_query_field
  (`fquery`,`ffield`,`title`,`width`,`findex`,`sortable`,`formatter`,`createdate`)
SELECT 'advanalysiswide','negativeStarImpact', UNHEX('E8B49FE99DA2E6989FE7BAA7E5BDB1E5938D'), '110', 52, NULL, 'num', NOW()
WHERE NOT EXISTS (SELECT 1 FROM db_admin.t_sys_query_field WHERE fquery='advanalysiswide' AND ffield='negativeStarImpact');
