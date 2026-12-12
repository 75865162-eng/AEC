# AEC-FORMULA-COVERAGE — 第一轮扫描覆盖报告

> 基线 `main @ c2ed4dda`　｜　2026-12-12　｜　**只读扫描，未改代码**
> 状态定义：`PASS`=公式已核对且与代码一致；`REVIEW`=已定位但口径需负责人确认；`DOC-FIX`=文档与代码不符；`NOT_SCANNED`=本轮未深入；`NOT_APPLICABLE`=无计算公式。

## 一、前端 715 个 Vue 文件扫描结果

扫描方式：正则提取 `×/÷`、`*100`、`/100`、`*0.x`、`toFixed`、`Math.round`、业务指标关键词（毛利/ACOS/CTR/同比/预测/补货/权重…），排除日期毫秒、分页、DOM 尺寸噪音。

| 业务域 | 文件数 | 含计算 | 无计算 | 深核页面 |
|---|---:|---:|---:|---|
| profit（利润/结算/财务） | 147 | 124 | 23 | 利润中心v2、calculator、profitReport/formula、settlement_sku |
| advertisement（广告） | 166 | 93 | 73 | adStatistics、overview、sp/sd/hsa 列表、bidding_tactics |
| sales（销量/补货/预测） | 17 | 17 | 0 | replenish、replenish3、forecast、inventory/planning |
| strategy（策略/季节） | 1 | 1 | 0 | dashboard(P4) |
| listing（ listing/分析） | 42 | 20 | 22 | analysisWide、analysis/data_deatils、sale_formula |
| order（订单/退款） | 55 | 41 | 14 | today、refund/summary、order_detail |
| warehouse（仓储/物流） | 144 | 88 | 56 | box_table、ship_plan、quote、inv |
| purchase（采购） | 22 | 19 | 3 | plan_amz、orders |
| dashboard/report（看板/报表） | 21 | 15 | 6 | adchart、personrank、performance |
| other（系统/其他） | 100 | 39 | 61 | — |
| **合计** | **715** | **457** | **258** | — |

- 计算表达式命中总数：**5576** 处。
- 完整逐文件清单：`AEC-715-Vue文件公式扫描清单-20261212.csv`（715 行，含每文件路径/业务域/行数/命中数/状态）。
- 说明：命中"含计算"不等于"存在业务公式"，其中包含大量金额格式化、分页换算、日期计算；深核以确定真实业务公式。

## 二、核心页面深核结论

| 页面 | 指标 | 状态 |
|---|---|---|
| listing/analysisWide | 毛利/毛利率/转化/ACoS/CTR/CPC/FBA可售天数 | 见 ISSUES P0-01/P0-04 |
| profit/profit_center_v2 | 毛利/毛利率(NEEDS_DATA) | PASS（同源，缺数据--） |
| profit/calculator | 体积重/单位换算/定价 | PASS（常量见 P2-01/02） |
| payment/profitReport/formula | 可配置毛利润构成 | PASS |
| advertisement/overview/adStatistics | CTR/CPC/ACoS/ACoAS/ROAS | PASS（ACoS vs ACoAS 已区分） |
| sales/replenish | 加权日均/旺季因子/建议补货量 | REVIEW（因子公式见字典） |
| sales/replenish3 | 三场景/逐日模拟 | PASS（在途按到货日，见 P1-01） |
| profit/seasonality | 季节权重/置信度 | REVIEW（常量待核准 P1-03） |
| profit/product_strategy | 经营标签(A/B/C/D/F) | PASS（标签流转，非数值公式） |
| strategy/dashboard | P4 五级优先级 | PASS（影子不自动执行 P1-04） |

## 三、后端计算引擎扫描结果

| 类别 | 数量 | 关键文件 |
|---|---:|---|
| 引擎/核心计算候选 Java | 110 | UniformProfitEngine、DemandForecastEngine、SeasonalityWeightEngine、ReplenishScenarioEngine、InventorySimulationEngine、ReplenishAdviceEngine、FunnelDiagnosisService、MatrixStrategyResolver、PriorityConflictResolver、EffectLearningEngine、InventoryHealthEngine、ProfitServiceImpl(1713行)、ReplenishCalcServiceImpl(497行) |
| 含计算的 Mapper XML | 951 | ReplenishMapper、ProductInOrderMapper、ProductInfoMapper、StrategyMapper、AmzPayment 结算等 |
| 定时任务（Quartz/Job） | 41 | 含 t_product_in_order 快照生成、广告同步、毛利重算等 |

## 四、覆盖缺口（本轮未深入， NON-BLOCKING）

1. 951 个 Mapper XML 的 SQL 公式未逐条审计 → 建议按高价值报表抽查。
2. `t_product_in_order` 快照生成定时任务的确切日期窗口未定位（P0-04）。
3. 各站点 `XXProfitServiceImpl` 与旧 `ProfitServiceImpl` 的公式差异未逐条比对（P0-03）。
4. 官方/竞品口径对照表见 `AEC-FORMULA-OFFICIAL-COMPARE.md`，竞品未公开处标注 NOT_PUBLIC。

> 第一轮为"发现 + 定位 + 分级"，未进入复算（阶段四）与验收（阶段八）。待基线确认。
