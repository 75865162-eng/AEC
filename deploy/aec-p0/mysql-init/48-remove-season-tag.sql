-- 48 - 删除经营标签「季节 D 维」历史数据。
-- 背景：本地产品已有独立的淡旺季月份权重表（1~12月权重）表达季节性，
--       经营标签五维（A生命周期/B库存健康/C经营策略/D季节/F经营目标）中的 D 维「季节」
--       （旺季/平季/淡季）已下线：界面/导入模板/导出/表头校验/重算引擎均已移除 D 维。
-- 本脚本清理标签表里残留的历史 D 维数据，避免"已下线维度仍在库中"造成误解。
-- 目标表：db_amazon.product_strategy_tags、db_amazon.product_strategy_history
-- 幂等：按 dimension='D' 删除，重复执行安全（第二次影响 0 行）。
-- 全限定 db_amazon. 前缀：migrate.sh 对 db_admin/db_ai 连接均会执行本脚本，多库执行安全。
-- 注意：按要求不建备份表；删除后该维度历史标签不可恢复（如需回退用 Github 历史版本重新部署并补录）。
SET NAMES utf8mb4;

DELETE FROM db_amazon.product_strategy_tags   WHERE dimension = 'D';
DELETE FROM db_amazon.product_strategy_history WHERE dimension = 'D';

-- 复核：以下两条应返回 0
-- SELECT COUNT(*) FROM db_amazon.product_strategy_tags   WHERE dimension = 'D';
-- SELECT COUNT(*) FROM db_amazon.product_strategy_history WHERE dimension = 'D';
