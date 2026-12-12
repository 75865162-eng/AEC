# AEC 智能补货引擎整改报告（交付物 8）

> 基线：`main @ e402458b`　｜　2026-12-12

## 一、三场景口径（已冻结，代码保持）

`ReplenishScenarioEngine`：
- 保守 CONSERVATIVE：自然需求×0.85，广告增量=0；
- 基准 BASE：自然需求×1.0，广告增量原值；
- 增长 GROWTH：自然需求×1.15，广告增量×1.15；
- MAX_FACTOR=1.30 上限；低基数/低置信度时系数=1、增长退化为基准（不放大）。

P3EngineTest 13/13 通过（三场景恒等式、广告不重复、低置信退化等）。

## 二、本轮口径修复（D6）

`forecast60/90` 由 ×2/×3 改为沿用 forecast30（版本升 v1.1.0-p3-scenario）。安全性：逐日模拟用 forecast30 日均基准，跨月由 simulationDays 驱动，与 forecast60/90 字段无关。

## 三、库存分列（D12）

`FbaInventorySplitEngine`（并行合入）区分：FBA即时可售/预留/在途/头程运输中/国内库存/待采购/预计到货/模拟可用库存。FbaInventorySplitEngineTest 4/4 通过。

## 四、逐日模拟（90~180天）

`P3ReplenishServiceImpl.recalculate`：
- simDays = clamp(simulationDays, 90, 180)；
- 到货批次按真实到货日建 `arrivalByDay`，`InventorySimulationEngine.buildArrivals` 按天过滤（晚于需求日不提前抵扣）；
- `simulate(fba, daily, arrivalByDay, simDays, targetMonths)` 产出 firstStockoutDay/Date；
- 补货量+最晚发货日由 adviceEngine 结合 leadDays/断货日/旺季联动。

## 五、问题解决核查

| 问题 | 处理 |
|---|---|
| 自然需求与广告增量重复计数 | 总需求=自然+广告增量，非历史总销量+广告归因（P3EngineTest恒等式验证） |
| 断货造成销量低估 | 低基数保护+人工确认标记 |
| 广告增量重复归因 | ad 为"相对当前策略增量"，非归因销售额 |
| 在途提前抵扣 | 按到货日建批次，按天过滤 |
| 过量补货 | MAX_FACTOR 1.30 + 场景系数上限 |

## 六、输出

建议采购量/采购日期/预计到货/断货风险/库存冗余风险/资金占用/三场景结果/数据完整度与置信度。全量为 dryRun 决策草稿，不自动执行真实采购。
