-- --------------------------------------------------------
-- 产品分析宽表-Customer Feedback 评论洞察话题落库表。
-- 数据来源：Amazon SP-API Customer Feedback API v2024-06-01 getItemReviewTopics。
-- 一个 ASIN 有多个正面/负面话题（一对多），故独立成表，不塞进 t_product_in_review。
-- 说明：star_rating_impact 是"话题对星级的影响分"，非商品平均星级；number_of_mentions 是话题提及人数，非评论总数。
-- --------------------------------------------------------
/*!40101 SET NAMES utf8 */;
/*!50503 SET NAMES utf8mb4 */;

CREATE TABLE IF NOT EXISTS `t_product_in_review_topic` (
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
