-- 清理补货建议中 amzn. 前缀（亚马逊代采/非自有SKU）的历史残留
-- 背景：源头计算 SQL (ReplenishCalcMapper.selectCalcSources) 已加
--       AND t.sku NOT LIKE 'amzn.%'，定时任务不再生成；本脚本清理存量。
-- 安全校验（生产 2026-12-07 实测）：
--   - 补货结果 2312 条中 amzn 前缀 876 条，sku/msku 判断一致(876/876, 0 不一致)
--   - 这 876 条正补货建议(final_qty>0)为 0 条，未被任何补货计划明细引用(0 条)
--   - 删除不会影响补货计算口径与计划链路
-- 幂等：重复执行第二次影响 0 行。

DELETE FROM t_replenish_result
WHERE sku LIKE 'amzn.%' OR msku LIKE 'amzn.%';

-- 校验：应为 0 行（存量已清空，源头已过滤不再新增）
-- SELECT COUNT(*) FROM t_replenish_result WHERE sku LIKE 'amzn.%' OR msku LIKE 'amzn.%';
