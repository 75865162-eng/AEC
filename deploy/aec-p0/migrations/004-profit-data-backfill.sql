-- ============================================================
-- AEC P0 · A3 数据补齐作业（从真实源表回填统一利润结果 v2）
-- 目标库：db_amazon  |  日期：2026-12-11  |  授权：用户 "授权做a1-a3"
-- 依据：PROFIT-FORMULA-SPEC.md 唯一公式 / A1 实测列 / A3 源表分布实测
--
-- 红线（严格遵守）：
--   1. 缺失不补零：源表全为 0 的字段(FIFO/仓储/广告分摊/fin_sum)一律写 NULL，
--      并写入 missing_items + data_completeness < 100，绝不写 0 冒充真实成本。
--   2. 符号规范：源表费用为负数(commission/fbafee/promotion)，扣减项取绝对值(ABS)。
--   3. 同源自洽：gross_profit 与 gross_margin 由同一表达式算出，
--      gross_margin = gross_profit / sales_income * 100；收入<=0 时为 NULL(展示 --)。
--   4. 只增不改：仅写新表 t_profit_result_v2，不动任何旧表。
--   5. 幂等：UNIQUE(uk_scope_period_ver) + INSERT ... ON DUPLICATE KEY UPDATE，
--      用 calc_version='v2.0.0-p0-backfill' 标识，可重复执行。
--   6. 可追溯：raw_data_version / cost_version / calc_scope / calc_time 全部落库。
--
-- 源表实测分布（A3 只读核查 2026-12-11）：
--   t_amz_settlement_summary_sku_month: 279 行, 160 SKU, 3 站点, 1 租户, 2026-10~12
--   principal/commission/fbafee 非零 241 行; rpt_adv_spend_fee 非零 156 行
--   share_adv_spend_fee / share_storage_fee / rpt_storage_fee /
--   local_fifo_cost / fin_sum_fee 非零均 0 行 => 全部保留 NULL
-- ============================================================
USE `db_amazon`;

INSERT INTO `t_profit_result_v2` (
  `scope_type`, `sku`, `asin`, `parentasin`, `groupid`, `marketplace`,
  `period`, `currency`,
  `sales_income`, `sales_adjust`, `other_income`,
  `platform_fee`, `refund_fee`, `ad_fee`, `storage_fee`,
  `purchase_cost`, `inbound_cost`, `custom_fee`,
  `gross_profit`, `gross_margin`,
  `data_completeness`, `missing_items`, `calc_version`, `raw_data_version`,
  `cost_version`, `calc_time`, `calc_scope`
)
SELECT
  'SKU' AS scope_type,
  s.sku, s.asin, s.parentasin, s.groupid, s.marketplace_name AS marketplace,
  s.posted_date AS period, s.currency,

  -- ===== 收入项 =====
  -- 销售收入 = principal（原始为正）
  NULLIF(s.principal, 0) AS sales_income,
  -- 销售调整收入 = shipping + promotion + coupon redemption（按原始符号，负数即扣减）
  NULLIF(s.shipping + s.promotion + s.share_coupon_redemption_fee, 0) AS sales_adjust,
  -- 其他收入 = FBA 赔偿(reimbursement) + disposal 等（按原始符号）
  NULLIF(s.share_reimbursement_fee + s.rpt_reimbursements_fee, 0) AS other_income,

  -- ===== 扣减项（统一取绝对值为正数金额，方向为扣减）=====
  ABS(s.commission) AS platform_fee,
  ABS(s.refund) AS refund_fee,
  -- 广告费：优先分摊口径；分摊为 0 时用报告口径 rpt_adv_spend_fee；两者皆 0/空 => NULL(缺失)
  CASE
    WHEN s.share_adv_spend_fee IS NOT NULL AND s.share_adv_spend_fee <> 0 THEN ABS(s.share_adv_spend_fee)
    WHEN s.rpt_adv_spend_fee   IS NOT NULL AND s.rpt_adv_spend_fee   <> 0 THEN ABS(s.rpt_adv_spend_fee)
    ELSE NULL
  END AS ad_fee,
  -- 仓储及服务费 = FBA费 + 仓储费 + 长期仓储（源表 storage 全 0，但 fbafee 有真实值，归入服务费）
  CASE
    WHEN (ABS(s.fbafee) + ABS(s.share_storage_fee) + ABS(s.share_long_storage_fee) + ABS(s.rpt_storage_fee)) <> 0
    THEN ABS(s.fbafee) + ABS(s.share_storage_fee) + ABS(s.share_long_storage_fee) + ABS(s.rpt_storage_fee)
    ELSE NULL
  END AS storage_fee,
  -- 采购成本 = local_fifo_cost（源表全 0 => NULL，缺失不补零）
  NULLIF(s.local_fifo_cost, 0) AS purchase_cost,
  -- 头程成本：源表无独立头程字段 => NULL（缺失）
  NULL AS inbound_cost,
  -- 自定义费用 = 财务费用 fin_sum_fee（源表全 0 => NULL）
  NULLIF(s.fin_sum_fee, 0) AS custom_fee,

  -- ===== 同源自洽：毛利润 = 各项收入 - 各项扣减（NULL 项当 0 参与，但保留原列 NULL 语义）=====
  -- 收入合计
  ( COALESCE(s.principal, 0)
    + COALESCE(s.shipping + s.promotion + s.share_coupon_redemption_fee, 0)
    + COALESCE(s.share_reimbursement_fee + s.rpt_reimbursements_fee, 0) )
  -- 扣减合计
  - ( ABS(COALESCE(s.commission, 0))
      + ABS(COALESCE(s.refund, 0))
      + ABS(COALESCE(s.fbafee, 0))
      + ABS(COALESCE(s.share_storage_fee, 0)) + ABS(COALESCE(s.share_long_storage_fee, 0)) + ABS(COALESCE(s.rpt_storage_fee, 0))
      + CASE WHEN s.share_adv_spend_fee IS NOT NULL AND s.share_adv_spend_fee <> 0 THEN ABS(s.share_adv_spend_fee)
             WHEN s.rpt_adv_spend_fee <> 0 THEN ABS(s.rpt_adv_spend_fee) ELSE 0 END
      + COALESCE(s.local_fifo_cost, 0)
      + COALESCE(s.fin_sum_fee, 0) ) AS gross_profit,

  -- 毛利率 = 毛利润 / 销售收入 * 100；收入<=0 或 NULL => NULL(展示 --)，不除零
  CASE
    WHEN s.principal IS NULL OR s.principal <= 0 THEN NULL
    ELSE ROUND(
      ( ( COALESCE(s.principal, 0)
          + COALESCE(s.shipping + s.promotion + s.share_coupon_redemption_fee, 0)
          + COALESCE(s.share_reimbursement_fee + s.rpt_reimbursements_fee, 0) )
        - ( ABS(COALESCE(s.commission, 0)) + ABS(COALESCE(s.refund, 0)) + ABS(COALESCE(s.fbafee, 0))
            + ABS(COALESCE(s.share_storage_fee, 0)) + ABS(COALESCE(s.share_long_storage_fee, 0)) + ABS(COALESCE(s.rpt_storage_fee, 0))
            + CASE WHEN s.share_adv_spend_fee <> 0 THEN ABS(s.share_adv_spend_fee) WHEN s.rpt_adv_spend_fee <> 0 THEN ABS(s.rpt_adv_spend_fee) ELSE 0 END
            + COALESCE(s.local_fifo_cost, 0) + COALESCE(s.fin_sum_fee, 0) )
      ) / s.principal * 100, 8)
  END AS gross_margin,

  -- ===== 数据完整率与缺失标注 =====
  -- 10 个成本/收入项中已采集的比例；实测：principal/commission/fbafee 有值，
  -- FIFO/仓储/广告分摊/头程/fin_sum 全缺 => completeness 明显 < 100
  ROUND(
    ( 1  -- sales_income
      + IF(COALESCE(s.shipping,0)+COALESCE(s.promotion,0)+COALESCE(s.share_coupon_redemption_fee,0) <> 0, 1, 0)
      + IF(COALESCE(s.share_reimbursement_fee,0)+COALESCE(s.rpt_reimbursements_fee,0) <> 0, 1, 0)
      + IF(COALESCE(s.commission,0) <> 0, 1, 0)
      + IF(COALESCE(s.refund,0) <> 0, 1, 0)
      + IF(COALESCE(s.share_adv_spend_fee,0) <> 0 OR COALESCE(s.rpt_adv_spend_fee,0) <> 0, 1, 0)
      + IF(ABS(COALESCE(s.fbafee,0))+ABS(COALESCE(s.share_storage_fee,0))+ABS(COALESCE(s.rpt_storage_fee,0)) <> 0, 1, 0)
      + IF(COALESCE(s.local_fifo_cost,0) <> 0, 1, 0)
      + 0  -- 头程: 源表无此字段, 恒缺
      + IF(COALESCE(s.fin_sum_fee,0) <> 0, 1, 0)
    ) / 10 * 100, 2) AS data_completeness,

  CONCAT_WS(';',
    IF(COALESCE(s.local_fifo_cost,0)=0, '缺产品采购成本', NULL),
    IF(COALESCE(s.share_adv_spend_fee,0)=0 AND COALESCE(s.rpt_adv_spend_fee,0)=0, '缺广告推广费', NULL),
    IF(ABS(COALESCE(s.fbafee,0))+ABS(COALESCE(s.share_storage_fee,0))+ABS(COALESCE(s.rpt_storage_fee,0))=0, '缺仓储服务费', NULL),
    '缺头程物流费',
    IF(COALESCE(s.fin_sum_fee,0)=0, '缺财务费用', NULL)
  ) AS missing_items,

  'v2.0.0-p0-backfill' AS calc_version,
  CONCAT('src=t_amz_settlement_summary_sku_month;maxposted=', (SELECT MAX(posted_date) FROM t_amz_settlement_summary_sku_month)) AS raw_data_version,
  'fifo=v0(no-history-in-source)' AS cost_version,
  NOW() AS calc_time,
  CONCAT('A3.backfill;group=', s.groupid, ';rows=279;backfill-at=', DATE_FORMAT(NOW(),'%Y-%m-%d %H:%i:%s')) AS calc_scope

FROM t_amz_settlement_summary_sku_month s
WHERE s.sku IS NOT NULL AND s.sku <> ''
ON DUPLICATE KEY UPDATE
  `sales_income`      = VALUES(`sales_income`),
  `sales_adjust`      = VALUES(`sales_adjust`),
  `other_income`      = VALUES(`other_income`),
  `platform_fee`      = VALUES(`platform_fee`),
  `refund_fee`        = VALUES(`refund_fee`),
  `ad_fee`            = VALUES(`ad_fee`),
  `storage_fee`       = VALUES(`storage_fee`),
  `purchase_cost`     = VALUES(`purchase_cost`),
  `inbound_cost`      = VALUES(`inbound_cost`),
  `custom_fee`        = VALUES(`custom_fee`),
  `gross_profit`      = VALUES(`gross_profit`),
  `gross_margin`      = VALUES(`gross_margin`),
  `data_completeness` = VALUES(`data_completeness`),
  `missing_items`     = VALUES(`missing_items`),
  `raw_data_version`  = VALUES(`raw_data_version`),
  `calc_time`         = VALUES(`calc_time`),
  `calc_scope`        = VALUES(`calc_scope`),
  `updated_at`        = CURRENT_TIMESTAMP;

-- ============================================================
-- 校验查询（执行后手工核对）
-- SELECT COUNT(*) 回填行数, SUM(gross_profit IS NOT NULL) 有毛利,
--        SUM(gross_margin IS NULL) 毛利率展示--,
--        SUM(data_completeness<100) 不完整标注行数
--   FROM t_profit_result_v2 WHERE calc_version='v2.0.0-p0-backfill';
-- 自洽校验: SUM(ABS(gross_margin - ROUND(gross_profit/sales_income*100,8))>0.01) 应为 0
-- ============================================================
