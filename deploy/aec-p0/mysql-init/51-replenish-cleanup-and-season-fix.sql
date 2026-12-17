-- =====================================================================
-- AEC 补货建议战略升级 · 数据止血 + 上线配置（幂等，可重复执行）
-- 目的：清理 t_replenish_result 新旧重复行、修正 msku 口径、订正季节权重站点、
--       调整季节强度、合并菜单入口（旧「补货建议」指向智能补货中心）
-- 日期：2026-12-18
-- 说明：迁移器对 db_admin/db_ai 各执行一次，故全部语句须幂等；
--       db_amazon 业务表一律用 db_amazon. 前缀（跨库同实例）。
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1. 补货结果表：备份 + 清理旧行 + 修正 msku 口径
--    背景：历史两代引擎分别以 msku=SKU(旧) 与 msku=ASIN(新) 写入，
--    唯一键 uk_product(shopid,msku,marketplaceid) 下产生 748 对重复行。
--    旧行 calc_version IS NULL 共 901 行（数据停在 12-08~12-13），已被 12-17 新行取代。
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS db_amazon.t_replenish_result_bak_20261218 AS
  SELECT * FROM db_amazon.t_replenish_result;

-- 删除被取代的旧行（calc_version 为 NULL 的旧引擎快照）
DELETE FROM db_amazon.t_replenish_result WHERE calc_version IS NULL;

-- 修正 msku：把历史误写成 ASIN 的 msku 统一回填为卖家 SKU（与唯一键语义、P3 取数一致）
UPDATE db_amazon.t_replenish_result SET msku = sku WHERE msku <> sku AND sku IS NOT NULL AND sku <> '';

-- ---------------------------------------------------------------------
-- 2. 季节权重：备份 + 站点订正（MX→US）+ 留痕
--    背景：12-17 批量导入把大量「美国站」权重误存成墨西哥站 marketplaceid。
--    与 US 现有行重叠的 sku：删除 MX 行、保留 US 行；其余 MX 行统一改回 US。
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS db_amazon.product_seasonality_weights_bak_20261218 AS
  SELECT * FROM db_amazon.product_seasonality_weights;

-- 2.1 留痕：为将被订正的 MX 行写入历史（marketplaceid 记为 US，权重值不变；幂等）
INSERT INTO db_amazon.product_seasonality_weight_history
  (seller_account_id, sku, marketplaceid, old_weights, new_weights,
   old_source, new_source, old_confidence, new_confidence, change_reason, operator)
SELECT NULL, w.sku, 'ATVPDKIKX0DER', NULL, NULL,
       w.source, w.source, w.confidence, w.confidence,
       '站点订正: MX(A1AM78C64UM0Y8)->US(ATVPDKIKX0DER)（批量导入站点误配，2026-12-18 修正）',
       NULL
FROM db_amazon.product_seasonality_weights w
WHERE w.marketplaceid = 'A1AM78C64UM0Y8'
  AND NOT EXISTS (
    SELECT 1 FROM db_amazon.product_seasonality_weight_history h
    WHERE h.sku = w.sku
      AND h.change_reason LIKE '站点订正: MX(A1AM78C64UM0Y8)->US%'
  );

-- 2.2 删除与 US 现有行重叠的 MX 行（保留 US 行，避免唯一键 uk_sku_market 冲突）
DELETE w FROM db_amazon.product_seasonality_weights w
JOIN db_amazon.product_seasonality_weights us
  ON us.sku = w.sku AND us.marketplaceid = 'ATVPDKIKX0DER'
WHERE w.marketplaceid = 'A1AM78C64UM0Y8';

-- 2.3 剩余 MX 行统一订正为 US
UPDATE db_amazon.product_seasonality_weights
SET marketplaceid = 'ATVPDKIKX0DER'
WHERE marketplaceid = 'A1AM78C64UM0Y8';

-- ---------------------------------------------------------------------
-- 3. 季节强度：0.15 → 0.8（让「填写的淡旺季」明显作用于补货数量；0~1 可调）
-- ---------------------------------------------------------------------
UPDATE db_amazon.t_replenish_config SET season_intensity = 0.80, season_enabled = b'1'
WHERE shopid = 26138972975530053;

-- ---------------------------------------------------------------------
-- 4. 菜单合并：旧「补货建议」指向智能补货中心页面；隐藏重复入口「智能补货中心」
-- ---------------------------------------------------------------------
UPDATE db_admin.t_sys_menu
SET component = 'amazon/sales/replenish3/index'
WHERE id = 1012214;

UPDATE db_admin.t_sys_menu
SET visible = 0
WHERE id = 1012221;
