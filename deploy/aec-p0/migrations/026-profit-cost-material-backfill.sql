-- ============================================================================
-- 销售利润战略升级 · 成本数据链路补齐（2026-12-17 落地版）
-- 目标库：db_amazon
-- 用户裁决(2026-12-17)：先补成本数据链路 → 单店验收；只做结构、不造数据。
--
-- 【生产只读探查结论 —— 决定本脚本口径的关键事实】
--   1) 所有真实采购/头程批次源表在生产均 0 行：
--        db_amazon.t_erp_ship_inbounditem / t_erp_ship_v2_inboundshipment_item /
--        db_amazon.t_amz_rpt_orders_fulfilled_shipments_fee / db_amazon.t_profit_cost_history
--      → 真实 FIFO 批次成本不存在，回填 local_fifo_cost 只会得到 0 行（原 v1 版脚本废弃原因）。
--   2) 系统内唯一有数的采购成本源是 db_amazon.t_profit_result_v2：
--        369/369 行有 purchase_cost，cost_version=local_product_price=asin-matched（物料参考价，估算）
--        inbound_cost 369 行全 NULL（无真实头程）
--   3) 结算宽表 t_amz_settlement_summary_sku_month：local_price 覆盖 160/369，缺 209 行；
--       缺失的 209 行 100% 能按 (sku, period=posted_date, marketplace=marketplace_name) 关联到 v2。
--
-- 【本次落地动作】
--   把 t_profit_result_v2 的物料参考价 purchase_cost 回填到结算宽表缺失的 local_price（209 行），
--   使采购成本覆盖 160→369（100%）。走 local_price 路径 = 引擎标 MATERIAL_REFERENCE「物料表参考单价」
--   估算来源，绝不写入 local_fifo_cost（那会被误标 ACTUAL_BATCH 真实成本 → 造假）。
--   头程成本因源头真实数据为 0，保持缺失/估算，不臆造。
--
-- 【纪律】
--   1. 幂等：仅当 local_price IS NULL 或 =0 才回填，保留已有非零值；重跑结果一致。
--   2. 只 UPDATE local_price 一个成本字段，不碰任何结算金额/费用字段。
--   3. 关联键 (sku, posted_date, marketplace_name) 在 v2 唯一（已验证 dup_keys=0），无一对多放大。
--   4. 回填值为物料参考价（估算），非真实成本；来源由引擎按 material 路径自动标注，诚实。
--   5. 单店结构：关联键含站点，天然支持多店；本次对全库生效，验收只取当前 1 店。
--   6. 回滚：rollback-026-profit-cost-material-backfill.sql
-- ============================================================================
SET NAMES utf8mb4;

-- ---------------------------------------------------------------------------
-- 第 1 步（幂等回填）：v2 物料参考价 → 结算宽表 local_price（仅填 NULL/0）
-- ---------------------------------------------------------------------------
UPDATE db_amazon.t_amz_settlement_summary_sku_month s
JOIN db_amazon.t_profit_result_v2 v
  ON v.sku = s.sku
 AND v.period = s.posted_date
 AND v.marketplace = s.marketplace_name
SET s.local_price = ROUND(ABS(v.purchase_cost), 8)
WHERE (s.local_price IS NULL OR s.local_price = 0)
  AND v.purchase_cost IS NOT NULL
  AND v.purchase_cost <> 0;

-- ---------------------------------------------------------------------------
-- 第 2 步（验收查询，只读）：回填后覆盖率应为 369/369
--   SELECT COUNT(*) AS total,
--          SUM(local_price IS NOT NULL AND local_price<>0) AS has_cost
--   FROM db_amazon.t_amz_settlement_summary_sku_month;
-- ---------------------------------------------------------------------------
