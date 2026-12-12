-- ============================================================
-- AEC 经营计算整改 · forecast60/90 历史旧口径治理（011）
-- 目标库：db_amazon  |  日期：2026-12-12  |  授权：AEC ERP 终极生产上线任务书 3.6 / D6
-- 目标口径（冻结）：forecast60/90 沿用 forecast30，不按 ×2/×3 线性放大。
--   真正的 60/90/180 天需求由 P3 InventorySimulationEngine.simulationDays(90~180) 逐日模拟驱动，
--   与 forecast60/90 字段无关（全仓确认 Java 侧无 get 消费者）；本字段仅为展示/参考值，
--   旧版 ×2/×3 会把短窗口需求误当"已核算的 60/90 天真实需求"，误导补货决策。
--
-- 影响分析（生产 db_amazon 只读，2026-12-12）：
--   product_demand_forecasts 共 1440 行；其中 18 行 forecast_60>forecast_30，
--   18 行均为精确 ×2 / ×3（r60=2.00, r90=3.00），formula_version='v1.0.0-p1-forecast'，
--   均为 US 站（ATVPDKIKX0DER）。其余 1422 行 forecast60=forecast30（低基数夹逼或本就同值），无需改动。
--
-- 红线遵守：
--   1. 不覆盖原始销量/订单数据：仅更新派生字段 forecast_60/forecast_90 与口径版本/时间，
--      不触碰 sales_today/seven/fifteen/month、natural_forecast、ad_incremental 等原始与输入字段。
--   2. 先备份后操作：更新前把 18 行原始值完整落入备份表，可追溯、可回滚。
--   2. 标记旧版本：把被治理行的 formula_version 升级为 'v1.1.0-p1-forecast'（与引擎新版本一致），
--      旧值已完整保存在备份表，历史可追溯。
--   3. 幂等：备份用 INSERT IGNORE；UPDATE 条件限定"仍为旧口径的倍数行"，
--      重复执行时无匹配行即 0 影响，可断点续跑。
--   4. 可对账：脚本含迁移前后数量对账 SELECT。
--
-- 回滚：见文件末尾（从备份表恢复原 forecast_60/90/version/calc_time）。
-- ============================================================
USE `db_amazon`;

-- ------------------------------------------------------------
-- 1) 备份：建立/复用备份表，先完整留存待治理的旧口径行（幂等）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `product_demand_forecasts_bak_20261212` LIKE `product_demand_forecasts`;

INSERT IGNORE INTO `product_demand_forecasts_bak_20261212`
SELECT * FROM `product_demand_forecasts`
WHERE `forecast_60` > `forecast_30`
   OR `forecast_90` > `forecast_30`;

-- ------------------------------------------------------------
-- 2) 迁移前对账：记录治理前行数（期望 18）
-- ------------------------------------------------------------
SELECT COUNT(*) AS before_old_scaled_rows
FROM `product_demand_forecasts`
WHERE `forecast_60` > `forecast_30` OR `forecast_90` > `forecast_30`;

-- ------------------------------------------------------------
-- 3) 治理：把旧口径 ×2/×3 的派生值改为沿用 forecast30（幂等）
--    条件限定 forecast_60>forecast_30 或 forecast_90>forecast_30，重复执行时 0 影响。
--    保留原始销量/自然需求/广告增量字段不变，仅改派生预测与口径版本/时间。
-- ------------------------------------------------------------
UPDATE `product_demand_forecasts`
SET `forecast_60` = `forecast_30`,
    `forecast_90` = `forecast_30`,
    `formula_version` = 'v1.1.0-p1-forecast-remediated',
    `calc_time` = NOW()
WHERE `forecast_60` > `forecast_30` OR `forecast_90` > `forecast_30`;

-- ------------------------------------------------------------
-- 4) 迁移后对账：旧口径行应归零；备份表应保留治理前行数
-- ------------------------------------------------------------
SELECT
  (SELECT COUNT(*) FROM `product_demand_forecasts`
     WHERE `forecast_60` > `forecast_30` OR `forecast_90` > `forecast_30`) AS after_old_scaled_rows,
  (SELECT COUNT(*) FROM `product_demand_forecasts`) AS total_rows,
  (SELECT COUNT(*) FROM `product_demand_forecasts_bak_20261212`) AS backup_rows;

-- ------------------------------------------------------------
-- 回滚（人工确认后方可执行）：从备份表恢复派生字段与版本
--   UPDATE product_demand_forecasts t
--     JOIN product_demand_forecasts_bak_20261212 b ON b.id = t.id
--    SET t.forecast_60=b.forecast_60, t.forecast_90=b.forecast_90,
--        t.formula_version=b.formula_version, t.calc_time=b.calc_time;
-- ============================================================
