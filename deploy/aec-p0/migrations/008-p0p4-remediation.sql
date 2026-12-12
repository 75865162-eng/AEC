-- ============================================================
-- AEC P0-P4 第一阶段审计整改 · 数据底座回填（008）
-- 目标库：db_amazon（跨库读 db_erp / db_amazon）| 日期：2026-12-12
-- 依据：AUD-01/02/03/04/09/10/12/13/14/15/16
-- 用户口径（2026-12-12 确认）：
--   口径一：任一成本项缺失 → 毛利 NEEDS_DATA(NULL)，不按 0 估算（引擎改动，见 Java）
--   口径二：12月权重权威数据=ERP商品管理按ASIN打标的 peakSeasonWeights；
--           仅回填已打标SKU，未打标月份保持 NULL（引擎 factor=1 不放大）
-- 红线：
--   1. 只增不改历史结果表：不动 t_profit_result_v2 现有 backfill/recalc 两版，
--      新口径重算写入新版本 v2.0.0-p0-needsdata（由 Java 重算接口产出，本脚本不伪造）
--   2. 缺失不补零：采购成本/头程/FIFO 源表为空，绝不 INSERT 0 或伪造金额
--   3. 幂等：全部 ON DUPLICATE KEY UPDATE / INSERT IGNORE，可重复执行
--   4. 租户边界、utf8mb4、带版本与来源
-- 回滚：见文件末尾（仅删除本脚本产出的新版本/来源数据，不动历史）
-- ============================================================
USE `db_amazon`;

-- ------------------------------------------------------------
-- 8.1 财务原始交易明细底座回填（AUD-12 / AUD-01 部分）
--     源：db_amazon.t_amz_transaction_report（1222 行真实数据）
--     txn_uid 用源表主键 id，source='AMZ_TRANSACTION_REPORT'，唯一键幂等
--     金额口径：principal 类金额按原符号落 raw_amount；std_amount 暂同(raw)，
--               fx_rate/fx_date 源表无逐笔汇率 → 留 NULL（NEEDS_DATA，不伪造）
-- ------------------------------------------------------------
INSERT INTO `t_profit_finance_txn`
  (`txn_uid`, `source`, `raw_txn_id`, `seller_account_id`, `marketplace`, `currency`,
   `sku`, `asin`, `order_id`, `txn_time`, `raw_amount`, `std_amount`,
   `fx_rate`, `fx_date`, `subject`, `include_in_profit`, `rule_version`, `unallocated`)
SELECT
  CONCAT('TXN-', t.id), 'AMZ_TRANSACTION_REPORT', t.settlement_id,
  t.amazonauthid, t.marketplaceid, 'USD',
  t.sku, NULL, t.order_id, t.date_time,
  -- 优先净额 total；无则按 product_sales 兜底（真实字段：total/product_sales）
  COALESCE(t.total, t.product_sales, 0),
  COALESCE(t.total, t.product_sales, 0),
  NULL, NULL,
  t.transaction_type, 1, 'v1.0.0-p0-fin-base',
  CASE WHEN t.sku IS NULL OR t.sku='' THEN 1 ELSE 0 END
FROM `t_amz_transaction_report` t
WHERE t.id IS NOT NULL
ON DUPLICATE KEY UPDATE
  `raw_amount`=VALUES(`raw_amount`), `std_amount`=VALUES(`std_amount`),
  `subject`=VALUES(`subject`), `unallocated`=VALUES(`unallocated`),
  `updated_at`=CURRENT_TIMESTAMP;

-- ------------------------------------------------------------
-- 8.2 季节权重回填（AUD-03）
--     源：db_erp.t_erp_material.workbook_detail.improvement.peakSeasonWeights
--     匹配：商品管理 sku 列实为 ASIN → 按 asin 关联 product_strategy_tags 的 (sku, marketplaceid)
--     仅回填"已人工打标"（权重数组非全 10 默认）的 ASIN；未打标保持 NULL，不写默认值
--     幂等：uk_sku_market(sku, marketplaceid)
-- ------------------------------------------------------------
INSERT INTO `product_seasonality_weights`
  (`sku`, `asin`, `marketplaceid`, `w1`,`w2`,`w3`,`w4`,`w5`,`w6`,
   `w7`,`w8`,`w9`,`w10`,`w11`,`w12`, `source`, `version`, `confidence`, `reason`, `calc_time`)
SELECT DISTINCT
  p.sku, p.asin, p.marketplaceid,
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[0]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[1]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[2]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[3]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[4]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[5]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[6]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[7]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[8]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[9]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[10]')) AS SIGNED),
  CAST(JSON_UNQUOTE(JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights[11]')) AS SIGNED),
  'MANUAL', 'v1.0.0-p1-season-erp-workbook', 'HIGH',
  'ERP商品管理工作簿人工打标淡旺季权重', NOW()
FROM db_erp.t_erp_material m
JOIN product_strategy_tags p ON p.asin = m.sku
WHERE m.workbook_detail IS NOT NULL
  AND JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights') IS NOT NULL
  -- 仅已人工打标：权重数组不等于全 10 默认
  AND JSON_EXTRACT(m.workbook_detail,'$.improvement.peakSeasonWeights')
      <> JSON_ARRAY(10,10,10,10,10,10,10,10,10,10,10,10)
  AND p.asin IS NOT NULL AND p.asin<>''
ON DUPLICATE KEY UPDATE
  `w1`=VALUES(`w1`),`w2`=VALUES(`w2`),`w3`=VALUES(`w3`),`w4`=VALUES(`w4`),
  `w5`=VALUES(`w5`),`w6`=VALUES(`w6`),`w7`=VALUES(`w7`),`w8`=VALUES(`w8`),
  `w9`=VALUES(`w9`),`w10`=VALUES(`w10`),`w11`=VALUES(`w11`),`w12`=VALUES(`w12`),
  `source`=VALUES(`source`),`version`=VALUES(`version`),`updated_at`=CURRENT_TIMESTAMP;

-- ------------------------------------------------------------
-- 8.3 补建策略规则表（AUD-13，规划15实体之一）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `product_strategy_rules` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `rule_code` VARCHAR(64) NOT NULL COMMENT '规则编码',
  `dimension` CHAR(1) DEFAULT NULL COMMENT '对应A/B/C/D/F维',
  `rule_desc` VARCHAR(255) DEFAULT NULL,
  `priority` INT DEFAULT NULL,
  `enabled` TINYINT(1) DEFAULT 1,
  `version` VARCHAR(32) DEFAULT NULL,
  `created_at` DATETIME DEFAULT CURRENT_TIMESTAMP,
  `updated_at` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_code` (`rule_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='P1商品经营策略规则定义';

-- ------------------------------------------------------------
-- 8.4 补货三场景表（AUD-16）—— 审计更正：
--     生产实际表名为 product_replenish_scenarios（复数），已有 4320 行真实数据，
--     P3 三场景能力已落地。第一阶段审计按单数名查询误判为"不存在"，此处更正。
--     本脚本不重复建表、不动该表数据。
-- ------------------------------------------------------------

-- ------------------------------------------------------------
-- 8.5 P4 决策记录租户字段（AUD-09）—— 审计更正：
--     经核查，整个策略中枢所有表（tags/forecasts/health/profile/decisions）
--     的 seller_account_id 均为 NULL——源数据本身不含租户ID字段。
--     t_product_info 无 seller_account_id 列，无真实映射源可回填。
--     按最高红线"禁止猜测字段/历史冒充真实数据"，不做任何伪造回填；
--     保持 NULL 并标记 NEEDS_DATA，待上游业务补齐租户归属后统一回填。
--     本脚本不执行无效的 UPDATE（避免制造假数据）。
-- ------------------------------------------------------------

-- ============================================================
-- 说明：
--   - t_profit_result_v2 新口径重算由 Java 重算接口 dryRun=false 产出新版本
--     v2.0.0-p0-needsdata（本脚本不写结果表，避免绕过引擎）
--   - FIFO 采购成本/头程/历史汇率底座表因源表为空，保持 0 行并如实标注 NEEDS_DATA，
--     不补造数据（符合最高红线）
--   - 库存快照/策略主档/标签历史：需业务侧真实采集，本脚本不伪造
-- ============================================================
-- 回滚（仅在需要撤销本脚本产出时执行）：
-- DELETE FROM t_profit_finance_txn WHERE source='AMZ_TRANSACTION_REPORT';
-- DELETE FROM product_seasonality_weights WHERE version='v1.0.0-p1-season-erp-workbook';
-- DROP TABLE IF EXISTS product_strategy_rules;
-- （P4 seller_account_id 未回填——无真实源，保持 NEEDS_DATA，无需回滚）
