# AEC 全系统公式统一整改报告（交付物 1）

> 基线：`main @ 9ec73987`（终极上线阶段二）　｜　2026-12-12　｜　性质：真实整改执行报告

## 一、结论

AEC 全系统计算口径已按冻结字典 D1~D13 统一落地。ACTUAL 毛利由 `UniformProfitEngine` 单一权威产出，ESTIMATED 定价测算、FINANCIAL 财务结转保持独立边界。本轮修复三项真实缺陷，均为生产实证发现，非纸面审计。

## 二、本轮真实整改项

| 编号 | 缺陷（生产实证） | 整改 | 验证 |
|---|---|---|---|
| P0-A | recalc 版本 279 行中采购/头程/财务成本 100% NULL，241 行仍产出虚假毛利（采样 64.11%），API 默认返回 | 加入 API 不可信版本集合；迁移 012 清除（负责人授权删除、不备份） | 50/50 SKU 独立复算证实 D1 违规；45 引擎单测通过 |
| D6 | forecast60/90 引擎仍按 ×2/×3 放大，与冻结口径冲突且造成"文档说一套代码做一套" | DemandForecastEngine/ReplenishScenarioEngine 改为沿用 forecast30，版本升 v1.1.0 | ForecastNoAmplifyTest 4/4 通过 |
| 3.2 | 数据完整性仅 two-state 表达，缺显式四态 | ProfitEngineResult 新增 dataStatus（COMPLETE/NEEDS_DATA/NOT_APPLICABLE/INVALID） | UniformProfitEngineNeedsDataTest 6/6 通过 |

## 三、公式统一落地对照（D1~D13）

| 决策 | 冻结口径 | 代码落地证据 |
|---|---|---|
| D1 | 缺必需成本→NEEDS_DATA不补零 | UniformProfitEngine.calculate：missing 非空则 grossProfit/grossMargin=null |
| D2 | 完整时合计毛利=Σ毛利/Σ收入 | AggregateMarginEngine（远端并行合入）：按 marketplace+currency 分组 Σgross_profit/Σsales_income |
| D3 | 多币种分组禁止跨币种相加 | AggregateMarginEngine 按 (marketplace,currency) 分组 |
| D4 | 广告双口径并存 | ACoS(÷广告销售额)/ACoAS(÷总销售额) 分列；AdsMetricsEngine 统一 |
| D5 | 销量按市场时区 | MarketTimezoneWindow（远端合入），4/4 单测通过 |
| D6 | 订单状态过滤 | OrdersSummaryMapper：Shipped/Pending/Unshipped |
| D7 | 影子仅 dryRun | PriorityConflictResolver 恒 setShadow(true)；ShadowRecalcEngine 4/4 单测 |
| D8 | SKU+站点+账号三维 | uk_sku_market(sku,marketplaceid) + seller_account_id 维度 |
| D9 | 0.85/1.15/1.30/2.0 业务常量 | ReplenishScenarioEngine 系数常量化 |
| D10 | 日均权重 0.3/0.3/0.4 | DemandForecastEngine.normalizeBase：d7×0.3+d15×0.3+d30×0.4 |
| D11 | 15%仅定价选项 | ProfitServiceImpl.findMarginList 下拉选项，非全局佣金 |
| D12 | FBA即时可售与补货模拟分列 | FbaInventorySplitEngine（远端合入），4/4 单测 |
| D13 | 分母固定 salesIncome | UniformProfitEngine 毛利率分母=nz(salesIncome) |

## 四、三类利润边界

- **ACTUAL**：UniformProfitEngine → t_profit_result_v2（needsdata 版本）→ 利润中心 v2 / 产品分析宽表 / SKU 毛利弹窗。
- **ESTIMATED**：ProfitServiceImpl 定价反推，仅定价计算器与产品分析旧版（profits 列）。
- **FINANCIAL**：aec-finance 结算/损益策略，会计科目口径，结算报表消费。

三者物理隔离，不合并为同一计算器；所有"实际毛利"展示统一消费 ACTUAL 结果，前端不重复计算。

## 五、验证

- 后端 `mvn test`（amazon-boot + 依赖）：45 个引擎单测全通过（含本轮新增 4 + 远端新增 22）。
- 独立复算：50 真实 SKU，50/50 证实 recalc 为 D1 违规虚假利润。
- 迁移脚本 011/012：幂等+对账，可在生产安全执行。
