-- ============================================================
-- 021: 修正 DQ 规则 repair_route 失效路径（首页待完善"去修复"跳转）
-- 日期: 2026-12-16
-- 背景: 47-remove-product-strategy-menu.sql 下线了「商品策略中心」菜单，
--       且历史规则里的 /amazon/product/list、/amazon/adv/advertReport 均为
--       早已不在册的旧路径。导致首页待完善点"去修复"落到 404 页面。
-- 处理: 仅 UPDATE t_dq_rule.repair_route 为生产 t_sys_menu 在册的真实路径，
--       幂等，不改 check_sql/count_sql/evidence_sql/enabled/severity，不动业务数据。
-- 目录说明: migrations/(复数)不被 server-deploy 自动执行，需部署后手动执行本脚本。
-- 映射(全部经生产 t_sys_menu.path 核实存在):
--   /amazon/profit/product-strategy -> /erp/product/localproduct  (经营五维标签/目标维护页)
--   /amazon/product/list           -> /erp/product/localproduct  (商品主数据/上架日期维护页)
--   /amazon/adv/advertReport       -> /amazon/a/download          (广告报表下载页)
-- ============================================================
USE db_amazon;

UPDATE t_dq_rule
SET repair_route = '/erp/product/localproduct',
    remark = CONCAT(COALESCE(remark,''), ' [021修正修复路由: 原/amazon/profit/product-strategy已下线]'),
    updated_at = NOW()
WHERE rule_version = 'v1.0'
  AND rule_code IN ('TAG_NEEDS_DATA','STRATEGY_GOAL_MISSING')
  AND repair_route = '/amazon/profit/product-strategy';

UPDATE t_dq_rule
SET repair_route = '/erp/product/localproduct',
    remark = CONCAT(COALESCE(remark,''), ' [021修正修复路由: 原/amazon/product/list已不在册]'),
    updated_at = NOW()
WHERE rule_version = 'v1.0'
  AND rule_code IN ('PRODUCT_OPEN_DATE_MISSING','PRODUCT_KEY_MISSING')
  AND repair_route = '/amazon/product/list';

UPDATE t_dq_rule
SET repair_route = '/amazon/a/download',
    remark = CONCAT(COALESCE(remark,''), ' [021修正修复路由: 原/amazon/adv/advertReport已不在册]'),
    updated_at = NOW()
WHERE rule_version = 'v1.0'
  AND rule_code IN ('AD_REPORT_DATA_MISSING','AD_REPORT_STALE')
  AND repair_route = '/amazon/adv/advertReport';

-- 利润中心: 老路径 /amazon/profit/profitCenter 已不在册 -> /amazon/profit/v2 (利润中心V2)
UPDATE t_dq_rule
SET repair_route = '/amazon/profit/v2',
    remark = CONCAT(COALESCE(remark,''), ' [021修正修复路由: 原/amazon/profit/profitCenter已不在册]'),
    updated_at = NOW()
WHERE rule_version = 'v1.0'
  AND rule_code IN ('PROFIT_COST_MISSING','PROFIT_DATA_INCOMPLETE')
  AND repair_route = '/amazon/profit/profitCenter';

-- 季节权重: 季节预测中心已由 45-merge-seasonality-into-replenish.sql 下线并入补货 -> /amazon/sales/replenish3
UPDATE t_dq_rule
SET repair_route = '/amazon/sales/replenish3',
    remark = CONCAT(COALESCE(remark,''), ' [021修正修复路由: 季节已并入补货]'),
    updated_at = NOW()
WHERE rule_version = 'v1.0'
  AND rule_code = 'SEASON_WEIGHT_RANGE'
  AND repair_route = '/amazon/profit/seasonality';

SELECT rule_code, repair_route, enabled FROM t_dq_rule ORDER BY rule_code;
