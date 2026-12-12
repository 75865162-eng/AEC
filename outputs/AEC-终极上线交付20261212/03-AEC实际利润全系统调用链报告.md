# AEC 实际利润全系统调用链报告（交付物 3）

> 基线：`main @ 9ec73987`　｜　2026-12-12　｜　依据：全仓代码扫描 + 生产 DB 实证

## 一、ACTUAL 毛利唯一调用链

```
t_amz_settlement_summary_sku_month (结算原始数据)
  → ProfitV2ServiceImpl.recalculate() 映射为 ProfitEngineResult
      （收入按原始符号、费用取绝对值、缺失保持 null）
  → UniformProfitEngine.calculate()  【唯一权威计算】
      → 缺任一必需成本 → grossProfit/grossMargin=null (NEEDS_DATA)
      → 成本齐备 → 毛利=收入-各项；毛利率=毛利/销售收入×100
  → t_profit_result_v2 (calc_version=v2.0.0-p0-needsdata)
  → ProfitV2Controller /query (默认排除 backfill+recalc 虚假版本)
  → 前端 profit_center_v2 / analysisWide / SKU毛利弹窗
```

## 二、全仓利润计算点盘点

| 层 | 文件 | 性质 | 是否ACTUAL权威 |
|---|---|---|---|
| Engine | UniformProfitEngine.java | 实际毛利唯一计算 | ✅ 是 |
| Engine | AggregateMarginEngine.java | 合计毛利率（Σ/Σ，D2/D3） | ✅ 是（派生） |
| Service | ProfitV2ServiceImpl.java | 读源→引擎→落库 | ✅ 消费统一引擎 |
| Service | ProfitServiceImpl.java | 定价测算反推 | ❌ ESTIMATED（边界） |
| Service | aec-finance 损益策略 | 会计凭证结转 | ❌ FINANCIAL（边界） |
| Mapper | AmzSettlementSummarySkuMonthMapper.xml | 结算财务汇总 | ❌ FINANCIAL |
| Mapper | ProductInProfitMapper.xml | 定价测算落表 | ❌ ESTIMATED |
| 前端 | analysisWide/index.vue | 展示 grossProfit/grossMargin | ✅ 消费后端，无自算 |
| 前端 | profit_center_v2/index.vue | 展示权威结果 | ✅ 消费后端，前端仅本地过滤 |

## 三、重复/绕过/补零排查结论

| 排查项 | 结论 |
|---|---|
| 重复公式 | 已消除：前端不自算毛利；定价测算/财务结转按业务域独立，非重复 |
| 旧引擎绕过 | 已隔离：backfill(009删)、recalc(012删) 均从 API 与 DB 清除 |
| 前端自行计算 | 无：profit_center_v2/analysisWide 仅格式化展示 |
| 结算口径不一致 | 三类口径分域，不混用 |
| 缺失成本补零 | 已根治：引擎 missing→null；recalc 虚假利润本轮清除 |
| 币种混合 | AggregateMarginEngine 按 (marketplace,currency) 分组 |
| 合计行错误 | 合计毛利率=Σ毛利/Σ收入；宽表缺分母显示 -- |
| 历史版本混存 | 治理后仅留 needsdata 单一可信版本 |

## 四、复算验证

- 独立复算程序不调用被测引擎，纯 Python Decimal 按 D1 公式重算。
- 50 真实 SKU：50/50 证实 recalc 缺成本却有毛利（D1 违规），支撑本轮清除决策。
- needsdata 版本 279 行全部毛利 null，符合 NEEDS_DATA，正确。
