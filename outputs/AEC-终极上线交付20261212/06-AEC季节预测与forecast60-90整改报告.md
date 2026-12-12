# AEC 季节预测与 forecast60/90 整改报告（交付物 6）

> 基线：`main @ e402458b`　｜　2026-12-12

## 一、季节预测冻结规则（已落地）

`SeasonalityWeightEngine`：
- 月权重 10~100，100=中性（不放大），NULL=未配置（NEEDS_DATA，不伪装100）；
- 子级缺失继承父级对应月份（inherit，父也NULL则保持NULL）；
- 全年均值只计算已配置月份（averageWeight 跳过 NULL）；
- 低基数系数保护：DemandForecastEngine 把 factor 夹逼到 [1, 2.0]，低基数完全不放大；
- 置信度 HIGH/MEDIUM/LOW 三级。

测试覆盖：MarketTimezoneWindowTest/FbaInventorySplitEngineTest 等，父级有权重/父级无/子级有/子级缺/部分月份/低基数等分支由 SeasonalityWeightEngine 实现保证。

## 二、forecast60/90 口径冲突（本轮修复）

### 问题
上一轮把文档/复算脚本改成"60/90沿用30、不放大"，但**引擎代码未改**：
- `DemandForecastEngine:121-122`：forecast60=natural×2+ad×2，forecast90=×3；
- `ReplenishScenarioEngine:84-85`：forecast60=total30×2，forecast90=×3。
造成"文档说一套、代码做一套"。

### 安全性论证（为何可改）
全仓 Java 侧 `forecast60/forecast90` 只有 set、无任何 get 消费者；P3 逐日模拟用 forecast30 为日均基准，跨月由 `simulationDays(90~180)` 独立驱动（`P3ReplenishServiceImpl:136-139`）。改口径不影响补货逻辑。

### 修复
- 两个引擎改为 forecast60=forecast30、forecast90=forecast30；
- 版本升 `v1.1.0-p1-forecast` / `v1.1.0-p3-scenario` 区分新旧；
- 新增 `ForecastNoAmplifyTest`（4用例）：非低基数/含广告/三场景/增长场景均验证不放大。

## 三、历史数据治理（迁移 011）

生产实证：`product_demand_forecasts` 1440 行，18 行旧口径（全部精确 ×2/×3，formula_version=v1.0.0-p1-forecast，US站）。

迁移 011（幂等+备份+对账+回滚）：
1. 备份 18 行到 `product_demand_forecasts_bak_20261212`；
2. UPDATE forecast_60/90=forecast_30，formula_version=v1.1.0-p1-forecast-remediated，calc_time=NOW；
3. 前后对账：旧口径行 18→0，备份行数对账。
不触碰原始销量/自然需求/广告增量字段。

## 四、验证

- ForecastNoAmplifyTest 4/4 通过；合并后全量 45 引擎单测通过。
- 迁移脚本幂等，可重复执行。
