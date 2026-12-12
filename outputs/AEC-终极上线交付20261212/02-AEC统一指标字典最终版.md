# AEC 统一指标字典最终版（交付物 2）

> 基线：`main @ 9ec73987`　｜　2026-12-12　｜　状态：FROZEN（冻结）
> 说明：任务书 1.1/2.1 指定的 `10b-AEC-METRIC-DICTIONARY-v1.0-FROZEN.md` 在仓库中不存在；现有 `AEC-METRIC-DICTIONARY.md` 标注"第一轮草案"。本最终版以负责人亲自下达的任务书正文 D1~D13 为权威冻结口径编制，非臆造。

## 一、冻结决策总表

| 决策 | 最终口径 | 代码权威 |
|---|---|---|
| D1 | 缺失必需成本 → NEEDS_DATA，不补零 | UniformProfitEngine.calculate |
| D2 | 完整数据时合计毛利率 = 总毛利润/总收入 | AggregateMarginEngine（按站点+币种分组） |
| D3 | 多币种按站点分组，禁止跨币种相加 | AggregateMarginEngine.groupBy(marketplace,currency) |
| D4 | 广告费用双口径并存，清晰标注 | AdsMetricsEngine（ACoS/ACoAS/TACOS） |
| D5 | 销量窗口按市场时区 | MarketTimezoneWindow |
| D6 | 销量引入订单状态过滤 | OrdersSummaryMapper（Shipped/Pending/Unshipped） |
| D7 | 影子定时任务仅 dryRun | ShadowRecalcEngine / PriorityConflictResolver |
| D8 | SKU+站点+账号三维度复算 | uk_sku_market + seller_account_id |
| D9 | 0.85/1.15/1.30/2.0 为业务规则常量 | ReplenishScenarioEngine / DemandForecastEngine |
| D10 | 日均权重 0.3/0.3/0.4 | DemandForecastEngine.normalizeBase |
| D11 | 15%仅为定价选项，非全局佣金 | ProfitServiceImpl.findMarginList |
| D12 | FBA即时可售与补货模拟库存分列 | FbaInventorySplitEngine |
| D13 | 分母维持固定 salesIncome | UniformProfitEngine 毛利率计算 |

## 二、核心指标定义（选定）

| 指标 | 公式 | 缺失规则 | 单位/精度 |
|---|---|---|---|
| M-PROFIT-001 毛利润 | 收入+调整+其他−平台费−退款−广告−仓储−采购−头程−自定义 | 任一必需成本 null → null | 币种原值/字符串承载 |
| M-PROFIT-002 毛利率 | 毛利润/销售收入×100；收入≤0 → null | 同 001 | %/8位小数内部 |
| M-合计毛利率 | Σ毛利润/Σ销售收入×100（按站点+币种分组） | 任一行 NEEDS_DATA 或缺分母 → -- | % |
| M-AD-CTR | 点击/曝光×100 | 分母0 → 0 或 --（明确标注） | % |
| M-AD-CPC | 广告花费/点击 | 分母0 → 0 或 -- | 币种 |
| M-AD-ACoS | 广告花费/广告销售额×100 | 分母0保护 | % |
| M-AD-ACoAS | 广告花费/总销售额×100 | 分母0保护 | % |
| M-AD-ROAS | 广告销售额/广告花费 | 分母0保护 | 倍数 |
| M-销量7/15/30 | 近N天订单商品数之和（状态过滤+市场时区+SKU/站点/账号分组） | 缺窗口 → null | 件 |
| M-日均加权 | 7日均×0.3+15日均×0.3+30日均×0.4 | 缺周期按可用周期归一 | 件/天 |
| M-季节权重 | 月权重10~100，100中性，NULL=未配置；子缺继承父 | 未配置 → NEEDS_DATA 不伪装100 | 指数 |
| M-forecast30 | 自然需求×权重系数 + 广告增量 | 输入缺 → NEEDS_DATA | 件/30天 |
| M-forecast60/90 | 沿用 forecast30（不放大，D6） | 同 forecast30 | 件 |
| M-补货三场景 | 保守:自然×0.85+广告0；基准:自然×1.0+广告原值；增长:自然×1.15+广告×1.15；MAX1.30 | 低基数/低置信度不放大 | 件 |

## 三、数据完整性四态（3.2）

| 状态 | 含义 | 毛利字段 | 前端显示 |
|---|---|---|---|
| COMPLETE | 必需成本齐备且收入>0 | 确定值 | 正常数值 |
| NEEDS_DATA | 任一必需成本未采集 | null | -- + 缺失项 |
| NOT_APPLICABLE | 成本齐备但收入≤0 | 毛利率 null | -- |
| INVALID | 输入无法计算 | null | -- + 错误标注 |

> 红线：不得把 NULL 自动转 0；不得用默认佣金/默认采购成本/默认头程制造实际利润。
